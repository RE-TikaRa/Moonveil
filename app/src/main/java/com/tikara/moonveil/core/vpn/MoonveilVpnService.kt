package com.tikara.moonveil.core.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.app.NotificationCompat
import com.tikara.moonveil.R

class MoonveilVpnService : VpnService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification())
        return START_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_service_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun createNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.moonveil_icon)
            .setContentTitle(getString(R.string.vpn_service_notification_title))
            .setContentText(getString(R.string.vpn_service_notification_text))
            .setOngoing(true)
            .build()

    companion object {
        private const val CHANNEL_ID = "moonveil-vpn"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.tikara.moonveil.action.START_VPN"
        const val ACTION_STOP = "com.tikara.moonveil.action.STOP_VPN"

        fun startIntent(context: Context): Intent =
            Intent(context, MoonveilVpnService::class.java).setAction(ACTION_START)

        fun stopIntent(context: Context): Intent =
            Intent(context, MoonveilVpnService::class.java).setAction(ACTION_STOP)
    }
}
