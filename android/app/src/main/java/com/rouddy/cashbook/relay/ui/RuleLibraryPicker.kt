package com.rouddy.cashbook.relay.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rouddy.cashbook.relay.Graph
import com.rouddy.cashbook.relay.book.BookException
import com.rouddy.cashbook.relay.data.ParseMode
import com.rouddy.cashbook.relay.data.SourceType
import com.rouddy.cashbook.relay.ingest.LibraryRule
import kotlinx.coroutines.launch

@Composable
internal fun RuleLibraryPicker(
    source: SourceType,
    initialName: String,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onPick: (LibraryRule) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialName) }
    var searchedName by remember { mutableStateOf("") }
    var rules by remember { mutableStateOf(emptyList<LibraryRule>()) }
    var offset by remember { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun search(name: String, more: Boolean = false) {
        if (loading || name.isBlank()) return
        loading = true
        error = null
        searchedName = name
        if (!more) {
            rules = emptyList()
            hasMore = false
            offset = 0
        }
        scope.launch {
            try {
                val page = Graph.ruleLibrary.search(source, name, offset)
                rules = (rules + page.rules).distinctBy { it.id }
                offset += page.rules.size
                hasMore = page.hasMore
            } catch (e: BookException) {
                error = e.message ?: "서버 규칙을 불러오지 못했습니다"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(initialName) { search(initialName.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (source == SourceType.SMS) "서버 문자 규칙" else "이 앱의 서버 규칙") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (source == SourceType.SMS) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("문자 규칙 이름") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(enabled = !loading && query.isNotBlank(), onClick = { search(query.trim()) }) { Text("검색") }
                } else {
                    Text(initialName)
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    if (source == SourceType.NOTIFICATION && rules.isEmpty()) {
                        TextButton(onClick = { search(initialName) }) { Text("다시 불러오기") }
                    }
                }
                if (!loading && error == null && searchedName.isNotEmpty() && rules.isEmpty()) {
                    Text("가져올 수 있는 규칙이 없습니다.")
                }
                if (rules.isNotEmpty()) {
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(rules, key = { it.id }) { candidate ->
                            val definition = candidate.definition
                            val conditions = listOf(
                                definition.senders.joinToString(", "),
                                definition.titleContains,
                                definition.keywords,
                                if (definition.cancel) "취소·환불" else "",
                            ).filter(String::isNotBlank)
                            ListItem(
                                headlineContent = {
                                    val title = when {
                                        source == SourceType.SMS -> candidate.name
                                        definition.parseMode == ParseMode.SERVER -> "서버 해석"
                                        else -> definition.format
                                    }
                                    Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    val detail = if (source == SourceType.SMS) {
                                        conditions + if (definition.parseMode == ParseMode.SERVER) "서버 해석" else definition.format
                                    } else {
                                        conditions
                                    }
                                    if (detail.isNotEmpty()) {
                                        Text(detail.joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                },
                                trailingContent = { Text("가져오기", color = MaterialTheme.colorScheme.primary) },
                                modifier = Modifier.clickable { onPick(candidate) },
                            )
                        }
                        if (hasMore) {
                            item {
                                TextButton(enabled = !loading, onClick = { search(searchedName, more = true) }) { Text("더 보기") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCreate) { Text("새 규칙 만들기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
