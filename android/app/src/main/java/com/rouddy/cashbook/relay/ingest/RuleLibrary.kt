package com.rouddy.cashbook.relay.ingest

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rouddy.cashbook.relay.Graph
import com.rouddy.cashbook.relay.book.BookApi
import com.rouddy.cashbook.relay.book.BookException
import com.rouddy.cashbook.relay.data.AppJson
import com.rouddy.cashbook.relay.data.ParseMode
import com.rouddy.cashbook.relay.data.Rule
import com.rouddy.cashbook.relay.data.SourceType
import com.rouddy.cashbook.relay.data.Store
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

@Serializable
data class RuleDefinition(
    val senders: List<String>,
    val titleContains: String,
    val keywords: String,
    val parseMode: ParseMode,
    val format: String,
    val sendRawIfUnmatched: Boolean,
    val cancel: Boolean,
) {
    companion object {
        fun of(rule: Rule) = RuleDefinition(
            senders = if (rule.source == SourceType.SMS) rule.senders else emptyList(),
            titleContains = if (rule.source == SourceType.NOTIFICATION) rule.titleContains else "",
            keywords = rule.keywords,
            parseMode = rule.parseMode,
            format = rule.format,
            sendRawIfUnmatched = rule.sendRawIfUnmatched,
            cancel = rule.cancel,
        )
    }
}

@Serializable
data class LibraryRule(val id: String, val name: String, val source: SourceType, val definition: RuleDefinition) {
    fun copyToDevice(draft: Rule) = draft.copy(
        serverOwnerId = null,
        importedRuleId = id,
        name = if (source == SourceType.SMS) name else draft.appLabel.ifBlank { name },
        packageName = if (source == SourceType.NOTIFICATION) name else "",
        senders = definition.senders,
        titleContains = definition.titleContains,
        keywords = definition.keywords,
        parseMode = definition.parseMode,
        format = definition.format,
        sendRawIfUnmatched = definition.sendRawIfUnmatched,
        cancel = definition.cancel,
    )
}

@Serializable
data class RulePage(val rules: List<LibraryRule>, val hasMore: Boolean)

@Serializable
private data class RuleSearchData(val appRules: RulePage)

@Serializable
private data class SavedRule(val ownerId: Int)

@Serializable
private data class SaveRuleData(val saveAppRule: SavedRule)

@Serializable
private data class ReleaseRulesData(val releaseAppRules: Boolean)

private fun Rule.libraryName() = if (source == SourceType.NOTIFICATION) packageName else name

/** 서버 규칙을 다운로드하거나 기기에서 만든 규칙의 업로더 연결을 관리한다. */
class RuleLibrary(private val context: Context, private val store: Store) {
    private val edits = Mutex()

    suspend fun search(source: SourceType, name: String, offset: Int): RulePage {
        val api = CashbookApi(store.config().settings.token)
        val variables = buildJsonObject {
            put("source", source.name)
            put("name", name)
            put("offset", offset)
        }
        return BookApi.interpret(api.graphql(SEARCH, variables), RuleSearchData.serializer()).appRules
    }

    suspend fun save(draft: Rule) = edits.withLock {
        val config = store.config()
        val current = config.rules.firstOrNull { it.id == draft.id }
        val imported = draft.importedRuleId
        if (imported != null && config.rules.any { it.id != draft.id && (it.id == imported || it.importedRuleId == imported) }) {
            throw BookException("이미 이 기기에 저장된 규칙입니다", BookException.Kind.SERVER)
        }
        val owner = current?.serverOwnerId
        val needsUpload = imported == null && (
            current == null || owner == null ||
                draft.libraryName() != current.libraryName() || RuleDefinition.of(draft) != RuleDefinition.of(current)
        )
        // 서버가 저장을 끝낸 뒤 화면이 닫혀도 기기에 연결 정보를 남긴다.
        withContext(NonCancellable) {
            val linkedOwner = if (needsUpload) upload(CashbookApi(config.settings.token), draft, owner) else owner
            store.saveRule(draft.copy(serverOwnerId = linkedOwner))
        }
    }

    suspend fun delete(id: String) {
        edits.withLock { store.deleteRule(id) }
        scheduleSync(append = true)
    }

    suspend fun scheduleSync(append: Boolean = false) {
        val config = store.config()
        if (config.settings.token.isBlank()) return
        if (config.pendingRuleReleases.isEmpty() && config.rules.none(::needsMigration)) return
        val request = OneTimeWorkRequestBuilder<RuleSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        val policy = if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork("sync-app-rules", policy, request)
    }

    /** 앱 시작 시 예전 앱 알림 규칙을 한 번 올리고, 기기에서 지운 규칙의 연결을 해제한다. */
    suspend fun sync(): Boolean {
        val config = store.config()
        val token = config.settings.token
        if (token.isBlank()) return true
        val api = CashbookApi(token)
        var complete = true
        for (rule in config.rules.filter(::needsMigration)) {
            try {
                edits.withLock {
                    val current = store.config()
                    if (current.settings.token != token) return false
                    val latest = current.rules.firstOrNull { it.id == rule.id }?.takeIf(::needsMigration) ?: return@withLock
                    withContext(NonCancellable) {
                        store.setRuleOwner(latest.id, upload(api, latest, null))
                    }
                }
            } catch (e: BookException) {
                if (e.needsToken) return true
                complete = false
                if (e.kind == BookException.Kind.NETWORK) break
            }
        }
        for ((ownerId, releases) in config.pendingRuleReleases.groupBy { it.ownerId }) {
            for (batch in releases.chunked(30)) {
                if (store.config().settings.token != token) return false
                val variables = buildJsonObject {
                    put("ids", JsonArray(batch.map { JsonPrimitive(it.id) }))
                    put("ownerId", ownerId)
                }
                try {
                    val data = BookApi.interpret(api.graphql(RELEASE, variables), ReleaseRulesData.serializer())
                    if (data.releaseAppRules) store.completeRuleReleases(batch)
                } catch (e: BookException) {
                    return e.needsToken
                }
            }
        }
        return complete
    }

    private fun needsMigration(rule: Rule): Boolean =
        rule.source == SourceType.NOTIFICATION && rule.packageName.isNotBlank() &&
            rule.serverOwnerId == null && rule.importedRuleId == null

    private suspend fun upload(api: CashbookApi, rule: Rule, ownerId: Int?): Int {
        val variables = buildJsonObject {
            put("id", rule.id)
            if (ownerId != null) put("ownerId", ownerId)
            put("input", buildJsonObject {
                put("source", rule.source.name)
                put("name", rule.libraryName())
                put("definition", AppJson.encodeToJsonElement(RuleDefinition.serializer(), RuleDefinition.of(rule)))
            })
        }
        return BookApi.interpret(api.graphql(SAVE, variables), SaveRuleData.serializer()).saveAppRule.ownerId
    }

    private companion object {
        const val SEARCH = $$"""
            query AppRules($source: AppRuleSource!, $name: String!, $offset: Int!) {
              appRules(source: $source, name: $name, offset: $offset) {
                hasMore
                rules { id name source definition { senders titleContains keywords parseMode format sendRawIfUnmatched cancel } }
              }
            }
        """
        const val SAVE = $$"""
            mutation SaveAppRule($id: String!, $input: AppRuleInput!, $ownerId: Int) {
              saveAppRule(id: $id, input: $input, ownerId: $ownerId) { ownerId }
            }
        """
        const val RELEASE = $$"""
            mutation ReleaseAppRules($ids: [String!]!, $ownerId: Int!) {
              releaseAppRules(ids: $ids, ownerId: $ownerId)
            }
        """
    }
}

class RuleSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (Graph.ruleLibrary.sync() || runAttemptCount >= 5) Result.success() else Result.retry()
}
