package com.rouddy.cashbook.relay

import android.Manifest
import android.content.Context
import androidx.compose.runtime.Composable
import com.rouddy.cashbook.relay.data.Rule
import com.rouddy.cashbook.relay.source.MmsWorker
import com.rouddy.cashbook.relay.ui.RuleEditViewModel
import com.rouddy.cashbook.relay.ui.SmsRuleTarget
import com.rouddy.cashbook.relay.ui.SmsSamplePicker
import kotlinx.coroutines.launch

val smsCapture: SmsCapture? = DeviceSmsCapture

internal object DeviceSmsCapture : SmsCapture {
    override val receivePermission = Manifest.permission.RECEIVE_SMS
    override val readPermissions = listOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_MMS)

    override fun start(context: Context) {
        Graph.scope.launch {
            initCursor(context)
            MmsWorker.enqueue(context)
        }
    }

    override suspend fun initCursor(context: Context) = MmsWorker.initCursor(context)

    @Composable override fun RuleTarget(vm: RuleEditViewModel) = SmsRuleTarget(vm)
    @Composable override fun SamplePicker(rule: Rule, onDismiss: () -> Unit, onPick: (String) -> Unit) =
        SmsSamplePicker(rule, onDismiss, onPick)
}

@Suppress("UNUSED_PARAMETER")
fun acceptsNotificationFrom(context: Context, packageName: String): Boolean = true
