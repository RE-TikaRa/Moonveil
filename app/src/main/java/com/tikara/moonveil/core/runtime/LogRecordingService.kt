package com.tikara.moonveil.core.runtime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tikara.moonveil.MainActivity
import com.tikara.moonveil.R
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LogRecordingService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main)

    override fun onBind(intent: Intent) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (RuntimeLog.recording.value != null) return START_NOT_STICKY
        val channel = "moonveil-recording"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, getString(R.string.logs_title), NotificationManager.IMPORTANCE_LOW)
        )
        val open = Intent(this, MainActivity::class.java).setAction(OPEN_LOGS)
        val stop = Intent(this, LogRecordingService::class.java).setAction(STOP)
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.moonveil_icon)
            .setContentTitle(getString(R.string.log_recording))
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .addAction(R.drawable.moonveil_icon, getString(R.string.log_stop_capture),
                PendingIntent.getService(this, 0, stop, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
        startForeground(1002, notification)
        try {
            RuntimeLog.startRecording(cacheDir)
            scope.launch {
                RuntimeLog.recording.first { it == null }
                stopSelf()
            }
        } catch (error: IOException) {
            RuntimeLog.append("error", error.message.orEmpty())
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        RuntimeLog.stopRecording()
        super.onDestroy()
    }

    companion object {
        const val OPEN_LOGS = "com.tikara.moonveil.action.LOGS"
        private const val STOP = "com.tikara.moonveil.action.STOP_RECORDING"
    }
}
