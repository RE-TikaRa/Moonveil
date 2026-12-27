package com.tikara.moonveil.core.engine

import android.net.LocalServerSocket
import android.net.VpnService
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.xray.XrayCommandController
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class CoreRuntimeFactory(private val service: VpnService) {
    fun create(type: CoreType): CoreRuntime = when (type) {
        CoreType.Mihomo -> MihomoRuntime(service)
        CoreType.Xray -> XrayRuntime(File(service.applicationInfo.nativeLibraryDir))
        CoreType.SingBox -> SingBoxLibboxRuntime(service)
    }
}

internal class XrayRuntime(private val libraries: File) : CoreRuntime {
    override val type = CoreType.Xray
    override val supportsTun = true

    private val current = MutableStateFlow<CoreState>(CoreState.Stopped)
    override val state = current.asStateFlow()
    @Volatile private var child: Process? = null
    private var lastConfigurationPath: String? = null
    private var lastTun: TunConfiguration? = null

    override suspend fun start(configurationPath: String, tun: TunConfiguration?) {
        check(child == null)
        current.value = CoreState.Starting
        lastConfigurationPath = configurationPath
        lastTun = tun
        val configuration = File(configurationPath)
        val builder = command(libraries, type, requireNotNull(configuration.parentFile), "run", "-config", configurationPath)
        builder.environment()["MOONVEIL_PARENT"] = "1"
        try {
            val address = "moonveil-${UUID.randomUUID()}"
            val socket = if (tun != null) LocalServerSocket(address) else null
            val process = socket.use {
                if (socket != null) builder.environment()["MOONVEIL_TUN_SOCKET"] = address
                val started = builder.start()
                child = started
                monitor(started)
                if (socket != null && tun != null) sendTun(socket, tun)
                started
            }
            val control = XrayCommandController(libraries, configuration)
            control.dashboard()
            val version = control.version()
            check(process.isAlive) { "Xray 启动后退出" }
            current.compareAndSet(CoreState.Starting, CoreState.Running(version))
            check(current.value is CoreState.Running) { "Xray 已退出" }
        } catch (error: Exception) {
            stop()
            current.value = CoreState.Failed(error.message.orEmpty())
            throw error
        }
    }

    private fun sendTun(server: LocalServerSocket, tun: TunConfiguration) {
        val event = StructPollfd().apply {
            fd = server.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        check(Os.poll(arrayOf(event), 5000) == 1) { "Xray 等待 TUN 超时" }
        server.accept().use { client ->
            check(client.peerCredentials.uid == android.os.Process.myUid())
            client.setFileDescriptorsForSend(arrayOf(tun.descriptor.fileDescriptor))
            client.outputStream.write(1)
        }
    }

    private fun monitor(process: Process) {
        thread(isDaemon = true, name = "Xray") {
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val level = when {
                            "[Error]" in line -> "error"
                            "[Warning]" in line -> "warning"
                            else -> "info"
                        }
                        RuntimeLog.append(level, line)
                    }
                }
            } catch (error: IOException) {
                if (child === process) RuntimeLog.append("error", error.message.orEmpty())
            }
            val code = process.waitFor()
            if (child === process) current.value = CoreState.Failed("Xray 已退出，状态码 $code")
        }
    }

    override fun stop() {
        val process = child
        child = null
        if (process != null && process.isAlive) {
            process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
        }
        current.value = CoreState.Stopped
    }

    override suspend fun reload() {
        val configurationPath = lastConfigurationPath ?: return
        stop()
        start(configurationPath, lastTun)
    }
}
