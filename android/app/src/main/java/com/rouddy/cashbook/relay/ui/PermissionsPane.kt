package com.rouddy.cashbook.relay.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.rouddy.cashbook.relay.Graph
import com.rouddy.cashbook.relay.data.AppConfig
import com.rouddy.cashbook.relay.data.CASHBOOK_SERVER_URL
import com.rouddy.cashbook.relay.data.SourceType
import com.rouddy.cashbook.relay.smsCapture
import com.rouddy.cashbook.relay.source.RecentNotifications
import kotlinx.coroutines.launch

/** 화면이 다시 보일 때마다(설정 앱에서 돌아올 때) 새로 읽는 권한 상태와, 직접 새로 읽기 */
@Composable
fun rememberPermissionState(): Pair<PermissionState, () -> Unit> {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val state = remember(tick) { PermissionState.of(context) }
    return state to { tick++ }
}

/** 켜 둔 규칙에 필요한 권한 */
data class PermissionNeeds(val sms: Boolean, val notifications: Boolean) {
    fun missing(p: PermissionState, consent: Boolean): Boolean =
        (sms && !p.receiveSms) || (notifications && !(consent && p.notificationAccess))

    companion object {
        fun of(config: AppConfig?) = PermissionNeeds(
            sms = smsCapture != null && config?.rules?.any { it.enabled && it.source == SourceType.SMS } == true,
            notifications = config?.rules?.any { it.enabled && it.source == SourceType.NOTIFICATION } == true,
        )
    }
}

/** 설정 → 권한: 자동 입력에 필요한 권한·설정 */
@Composable
fun PermissionsPane(contentPadding: PaddingValues, config: AppConfig?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (permissions, refresh) = rememberPermissionState()
    val needs = PermissionNeeds.of(config)
    val consent = Graph.prefs.notificationConsent
    var showDisclosure by rememberSaveable { mutableStateOf(false) }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    if (showDisclosure) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text("알림으로 거래를 자동 입력할까요?") },
            text = {
                Text("가계부 자동 입력은 앱을 닫아도 다른 앱의 알림 제목과 본문을 읽습니다. " +
                    "규칙을 만들 때 샘플로 고를 수 있도록 최근 알림 최대 100개를 기기 메모리에 보관합니다. " +
                    "자동 업로드를 켜면 규칙에 맞는 알림 원문과 금액·가맹점 등 거래 정보를 가계부 서버($CASHBOOK_SERVER_URL)로 보냅니다. " +
                    "거절해도 대시보드와 수동 입력은 사용할 수 있습니다.")
            },
            confirmButton = {
                TextButton(onClick = {
                    Graph.prefs.recordNotificationConsent(true)
                    showDisclosure = false
                    if (!permissions.notificationAccess) openNotificationAccessSettings(context)
                }) { Text(if (permissions.notificationAccess) "동의" else "동의하고 설정 열기") }
            },
            dismissButton = {
                TextButton(onClick = {
                    Graph.prefs.recordNotificationConsent(false)
                    RecentNotifications.clear()
                    showDisclosure = false
                }) { Text("거절") }
            },
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                smsCapture?.let { capture ->
                    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                        refresh()
                        scope.launch { capture.initCursor(context) }
                    }
                    val onSmsPermission = { smsLauncher.launch(capture.permissions) }
                    StatusRow(
                        permissions.receiveSms,
                        needs.sms,
                        "문자 받기",
                        if (permissions.receiveSms) "허용됨" else "문자 규칙을 쓰려면 필요",
                        "허용",
                        onAction = onSmsPermission,
                    )
                    StatusRow(
                        permissions.readSms,
                        needs.sms,
                        "문자 읽기",
                        if (permissions.readSms) "허용됨 — 장문(LMS) 승인 문자도 받습니다" else "장문(LMS) 문자와 받은 번호 목록에 필요",
                        "허용",
                        onAction = onSmsPermission,
                    )
                }
                StatusRow(
                    consent && permissions.notificationAccess,
                    needs.notifications,
                    "알림 접근",
                    if (consent && permissions.notificationAccess) "알림 샘플과 자동 입력에 사용 중" else "앱 알림 규칙을 쓰려면 필요",
                    if (consent && permissions.notificationAccess) "동의 철회" else "알림 사용",
                    showActionWhenOk = true,
                ) {
                    if (consent && permissions.notificationAccess) {
                        Graph.prefs.recordNotificationConsent(false)
                        RecentNotifications.clear()
                    } else {
                        showDisclosure = true
                    }
                }
                StatusRow(
                    permissions.batteryUnrestricted,
                    false,
                    "배터리 최적화 제외",
                    if (permissions.batteryUnrestricted) "제외됨" else "알림을 놓치지 않으려면 권장",
                    "제외",
                ) { requestBatteryExemption(context) }
                StatusRow(
                    permissions.postNotifications,
                    false,
                    "실패 알림",
                    if (permissions.postNotifications) "업로드에 실패하면 알려 줍니다" else "업로드 실패를 알림으로 받으려면 허용",
                    "허용",
                ) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        if (needs.missing(permissions, consent)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "허용 버튼이 막혀 있으면 앱 정보 → ⋮ → '제한된 설정 허용' 후 다시 시도하세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { openAppDetails(context) }) { Text("앱 정보") }
            }
        }
        Text(
            "빨간 표시는 켜 둔 규칙에 필요한 권한입니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun StatusRow(ok: Boolean, required: Boolean, title: String, detail: String, action: String, showActionWhenOk: Boolean = false, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = if (ok) "정상" else "필요",
            tint = when {
                ok -> MaterialTheme.colorScheme.primary
                required -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.outline
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!ok || showActionWhenOk) TextButton(onClick = onAction) { Text(action) }
    }
}
