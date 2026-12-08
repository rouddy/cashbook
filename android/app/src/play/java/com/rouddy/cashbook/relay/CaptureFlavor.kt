package com.rouddy.cashbook.relay

import android.content.Context
import android.content.Intent
import android.provider.Telephony

val smsCapture: SmsCapture? = null

fun acceptsNotificationFrom(context: Context, packageName: String): Boolean {
    if (packageName == Telephony.Sms.getDefaultSmsPackage(context)) return false
    val smsDelivery = Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).setPackage(packageName)
    return context.packageManager.queryBroadcastReceivers(smsDelivery, 0).isEmpty()
}
