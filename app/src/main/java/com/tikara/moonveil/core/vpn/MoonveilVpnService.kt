package com.tikara.moonveil.core.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.app.NotificationCompat
import com.tikara.moonveil.R
import com.tikara.moonveil.core.clash.NativeCore
import java.io.File

private const val CONFIG_PATH_EXTRA = "config_path"
private const val CORE_DIR = "mihomo"
private const val CORE_LIBRARY = "libmihomo.so"

class MoonveilVpnService : VpnService() {
    private var coreProcess: Process? = null
    private var nativeCoreStarted = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification())
        intent?.getStringExtra(CONFIG_PATH_EXTRA)?.let(::startCore)
        return START_STICKY
    }

    override fun onDestroy() {
        coreProcess?.destroy()
        coreProcess = null
        if (nativeCoreStarted) {
            NativeCore.nativeStop()
            nativeCoreStarted = false
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startCore(configuration: String) {
        if (coreProcess?.isAlive == true || nativeCoreStarted) return

        val home = File(filesDir, CORE_DIR).apply { mkdirs() }
        val nativeResult = runCatching {
            NativeCore.nativeStart(home.absolutePath, configuration)
        }.getOrDefault(-1)
        if (nativeResult == 0) {
            nativeCoreStarted = true
            return
        }

        val executable = File(filesDir, "$CORE_DIR/$CORE_LIBRARY")
        executable.parentFile?.mkdirs()
        if (!executable.exists()) {
            File(applicationInfo.nativeLibraryDir, CORE_LIBRARY).inputStream().use { input ->
                executable.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
        executable.setExecutable(true, false)

        coreProcess = ProcessBuilder(
            executable.absolutePath,
            "-d", home.absolutePath,
            "-f", configuration,
            "-ext-ctl", "127.0.0.1:9090",
        )
            .directory(home)
            .redirectErrorStream(true)
            .start()
        Thread {
            coreProcess?.inputStream?.bufferedReader()?.use { reader ->
                while (reader.readLine() != null) {
                }
            }
        }.start()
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

        fun startProxyIntent(context: Context, configuration: String): Intent =
            startIntent(context).putExtra(CONFIG_PATH_EXTRA, configuration)

        fun stopIntent(context: Context): Intent =
            Intent(context, MoonveilVpnService::class.java).setAction(ACTION_STOP)
    }
}
