package com.rouddy.cashbook.relay.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rouddy.cashbook.relay.data.Rule
import com.rouddy.cashbook.relay.data.SourceType
import com.rouddy.cashbook.relay.acceptsNotificationFrom
import com.rouddy.cashbook.relay.smsCapture
import com.rouddy.cashbook.relay.source.RecentNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenPicker(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(title) },
                        navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "닫기") } },
                    )
                },
            ) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) { content() }
            }
        }
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
internal fun PickerEmptyText(text: String) {
    Text(text, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private data class InstalledApp(val packageName: String, val label: String)

/** 설치된 앱 목록에서 고른다. 최근 알림이 온 앱을 위에 보여 주고, 고르면 그 앱의 최근 알림을 샘플로 넘긴다. */
@Composable
fun AppPickerDialog(onDismiss: () -> Unit, onPick: (packageName: String, label: String, sample: String?) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val recent by RecentNotifications.items.collectAsStateWithLifecycle()
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val collator = Collator.getInstance(Locale.KOREAN)
            pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != context.packageName && acceptsNotificationFrom(context, it) }
                .map { InstalledApp(it, appLabel(context, it) ?: it) }
                .sortedWith { a, b -> collator.compare(a.label, b.label) }
        }
    }

    FullScreenPicker("앱 선택", onDismiss) {
        val all = apps
        if (all == null) {
            Loading()
            return@FullScreenPicker
        }
        val q = query.trim()
        fun matches(app: InstalledApp) = q.isEmpty() || app.label.contains(q, ignoreCase = true) || app.packageName.contains(q, ignoreCase = true)
        val latestByPackage = recent.groupBy { it.origin }.mapValues { it.value.first() }
        val recentApps = latestByPackage.keys.map { pkg -> all.firstOrNull { it.packageName == pkg } ?: InstalledApp(pkg, appLabel(context, pkg) ?: pkg) }
            .filter(::matches)
        val others = all.filter { it.packageName !in latestByPackage && matches(it) }

        Column {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("앱 이름 또는 패키지") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn {
                if (recentApps.isNotEmpty()) {
                    item { SectionTitle("최근 알림이 온 앱", Modifier.padding(start = 16.dp, top = 8.dp)) }
                    items(recentApps, key = { "recent-" + it.packageName }) { app ->
                        val latest = latestByPackage[app.packageName]
                        AppRow(app, latest?.fullText) { onPick(app.packageName, app.label, latest?.fullText) }
                    }
                    item { SectionTitle("모든 앱", Modifier.padding(start = 16.dp, top = 16.dp)) }
                }
                items(others, key = { it.packageName }) { app ->
                    AppRow(app, null) { onPick(app.packageName, app.label, null) }
                }
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, preview: String?, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { AppIcon(app.packageName) },
        headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                preview?.replace('\n', ' ') ?: app.packageName,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

/** 규칙 대상(번호/앱)의 최근 문자·알림에서 시험 샘플을 고른다. */
@Composable
fun SamplePickerDialog(rule: Rule, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    when (rule.source) {
        SourceType.SMS -> smsCapture?.SamplePicker(rule, onDismiss, onPick)
        SourceType.NOTIFICATION -> FullScreenPicker("최근 알림에서 샘플 고르기", onDismiss) {
            val recent by RecentNotifications.items.collectAsStateWithLifecycle()
            val list = recent.filter { it.origin == rule.packageName }
            if (list.isEmpty()) {
                PickerEmptyText(
                    "이 앱의 알림을 아직 받지 못했습니다. 알림 접근을 허용한 뒤 알림이 오면 여기에 나타납니다. " +
                        "(최근 알림은 기기 메모리에만 잠깐 두고, 앱을 다시 시작하면 지워집니다)",
                )
            } else {
                SampleList(list.map { Sample(it.fullText, it.receivedAt, null) }, onPick)
            }
        }
    }
}

internal data class Sample(val text: String, val time: Long, val label: String?)

@Composable
internal fun SampleList(samples: List<Sample>, onPick: (String) -> Unit) {
    LazyColumn {
        items(samples) { sample ->
            ListItem(
                modifier = Modifier.clickable { onPick(sample.text) },
                overlineContent = { Text(listOfNotNull(formatTime(sample.time), sample.label).joinToString(" · ")) },
                headlineContent = { Text(sample.text, maxLines = 6, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) },
            )
            HorizontalDivider()
        }
    }
}
