package com.rouddy.cashbook.relay

import android.content.Context
import androidx.compose.runtime.Composable
import com.rouddy.cashbook.relay.data.Rule
import com.rouddy.cashbook.relay.ui.RuleEditViewModel

/** 문자 포함판만 제공하는 수신·권한·받은편지함 기능. */
interface SmsCapture {
    val receivePermission: String
    val readPermissions: List<String>
    val permissions: Array<String> get() = (readPermissions + receivePermission).toTypedArray()

    fun start(context: Context)
    suspend fun initCursor(context: Context)

    @Composable fun RuleTarget(vm: RuleEditViewModel)
    @Composable fun SamplePicker(rule: Rule, onDismiss: () -> Unit, onPick: (String) -> Unit)
}
