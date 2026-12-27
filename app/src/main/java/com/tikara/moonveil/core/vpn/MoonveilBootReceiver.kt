package com.tikara.moonveil.core.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.settings.AppSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MoonveilBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val updated = intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!updated && intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val applicationContext = context.applicationContext
                com.tikara.moonveil.core.backup.BackupRepository(applicationContext).recoverPendingRestore()
                val settings = AppSettingsStore(applicationContext.moonveilDataStore).settings.first()
                val session = CoreSessionStore(applicationContext.moonveilDataStore).resumeRequest.first()
                ProfileRepository(applicationContext).scheduleAll()
                if (!(if (updated) settings.autoRestart else settings.autoStartEnabled) || session == null) return@launch
                if (session.tunEnabled && VpnService.prepare(applicationContext) != null) return@launch

                ContextCompat.startForegroundService(
                    applicationContext,
                    MoonveilVpnService.startIntent(applicationContext, session),
                )
            } catch (error: Exception) {
                com.tikara.moonveil.core.runtime.RuntimeLog.append("error", error.message.orEmpty())
            } finally {
                pendingResult.finish()
            }
        }
    }
}
