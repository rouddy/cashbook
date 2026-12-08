package com.rouddy.cashbook.relay.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rouddy.cashbook.relay.data.Rule
import com.rouddy.cashbook.relay.parse.PhoneNumber
import com.rouddy.cashbook.relay.DeviceSmsCapture
import com.rouddy.cashbook.relay.source.MessageReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SmsRuleTarget(vm: RuleEditViewModel) {
    var pickingSender by remember { mutableStateOf(false) }
    val rule = vm.rule
    var input by remember { mutableStateOf("") }
    SectionTitle("보내는 번호")
    if (rule.senders.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            rule.senders.forEach { number ->
                InputChip(
                    selected = false,
                    onClick = {},
                    label = { Text(PhoneNumber.format(number)) },
                    trailingIcon = {
                        IconButton(onClick = { vm.update { it.copy(senders = it.senders - number) } }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "$number 빼기", modifier = Modifier.size(18.dp))
                        }
                    },
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("번호 추가") },
            placeholder = { Text("예: 1544-7200") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.weight(1f),
        )
        TextButton(enabled = input.isNotBlank(), onClick = { if (vm.addSender(input)) input = "" }) { Text("추가") }
    }
    OutlinedButton(onClick = { pickingSender = true }, modifier = Modifier.fillMaxWidth()) { Text("받은 문자에서 번호 고르기") }
    Text(
        if (rule.senders.isEmpty()) {
            "번호를 비우면 모든 문자에 적용됩니다 (아래 형식이 맞는 문자만 보냅니다)."
        } else {
            "이 번호에서 온 문자(장문 LMS 포함)만 처리합니다. RCS(채팅+)로 오는 메시지는 문자 앱 알림 규칙으로 받으세요."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (pickingSender) {
        SenderPickerDialog(
            onDismiss = { pickingSender = false },
            onPick = { address, sample ->
                vm.addSender(address)
                if (vm.rule.sample.isBlank()) vm.update { it.copy(sample = sample) }
                pickingSender = false
            },
        )
    }
}

/** 문자 읽기 권한이 없으면 요청 화면을 보여 준다. 권한이 생기면 [content]를 그린다. */
@Composable
private fun RequireReadSms(content: @Composable (refresh: Int) -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    if (remember(refresh) { MessageReader.canRead(context) }) {
        content(refresh)
    } else {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("받은 문자를 보려면 문자 읽기 권한이 필요합니다. 문자는 기기 안에서만 읽고, 규칙에 맞는 문자만 서버로 보냅니다.")
            Button(onClick = { launcher.launch(DeviceSmsCapture.permissions) }) { Text("권한 허용") }
        }
    }
}

/** 받은 문자의 보낸 번호 목록에서 고른다. 고른 번호의 최근 문자를 샘플로 넘긴다. */
@Composable
private fun SenderPickerDialog(onDismiss: () -> Unit, onPick: (address: String, sample: String) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    FullScreenPicker("받은 문자에서 번호 고르기", onDismiss) {
        RequireReadSms { refresh ->
            val senders by produceState<List<MessageReader.Sender>?>(null, refresh) {
                value = withContext(Dispatchers.IO) { MessageReader.senders(context) }
            }
            val list = senders
            if (list == null) {
                Loading()
                return@RequireReadSms
            }
            val q = query.trim()
            val shown = list.filter {
                q.isEmpty() || it.address.contains(q) || PhoneNumber.normalize(it.address).contains(PhoneNumber.normalize(q)) ||
                    it.latest.body.contains(q, ignoreCase = true)
            }
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("번호 또는 내용 (예: 승인)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                if (shown.isEmpty()) PickerEmptyText("받은 문자가 없습니다.")
                LazyColumn {
                    items(shown, key = { it.address }) { sender ->
                        ListItem(
                            modifier = Modifier.clickable { onPick(sender.address, sender.latest.body) },
                            headlineContent = { Text(PhoneNumber.format(sender.address)) },
                            supportingContent = { Text(sender.latest.body, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(formatTime(sender.latest.date), style = MaterialTheme.typography.labelSmall)
                                    Text("${sender.count}건", style = MaterialTheme.typography.labelSmall)
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
internal fun SmsSamplePicker(rule: Rule, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    FullScreenPicker("받은 문자에서 샘플 고르기", onDismiss) {
        RequireReadSms { refresh ->
            val messages by produceState<List<MessageReader.Message>?>(null, refresh, rule.senders) {
                value = withContext(Dispatchers.IO) {
                    if (rule.senders.isEmpty()) MessageReader.recentMessages(context) else MessageReader.messagesFrom(context, rule.senders)
                }
            }
            val list = messages
            when {
                list == null -> Loading()
                list.isEmpty() -> PickerEmptyText("이 번호에서 받은 문자가 없습니다.")
                else -> SampleList(list.map { Sample(it.body, it.date, PhoneNumber.format(it.address) + if (it.mms) " · 장문" else "") }, onPick)
            }
        }
    }
}
