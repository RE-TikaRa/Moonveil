package com.tikara.moonveil

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

class SettingsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_SECRET_CODE && intent.action != "android.provider.Telephony.SECRET_CODE") return
        if (intent.dataString != "android_secret_code://66668345") return
        context.startActivity(Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_APPLICATION_PREFERENCES)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
