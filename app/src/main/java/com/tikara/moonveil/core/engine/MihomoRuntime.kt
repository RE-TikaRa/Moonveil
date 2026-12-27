package com.tikara.moonveil.core.engine

import com.tikara.moonveil.BuildConfig
import com.tikara.moonveil.core.clash.NativeCore
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class MihomoRuntime(private val service: android.net.VpnService? = null) : CoreRuntime {
    override val type = CoreType.Mihomo
    override val supportsTun = true
    private val current = MutableStateFlow<CoreState>(CoreState.Stopped)
    override val state = current.asStateFlow()
    private var started = false
    private var lastConfigurationPath: String? = null
    private var lastTun: TunConfiguration? = null
    private var protector: SocketProtector? = null

    override suspend fun start(configurationPath: String, tun: TunConfiguration?) {
        check(!started)
        current.value = CoreState.Starting
        lastConfigurationPath = configurationPath
        lastTun = tun
        try {
            val home = requireNotNull(File(configurationPath).parent)
            if (tun != null) protector = SocketProtector(requireNotNull(service))
            val result = NativeCore.start(home, configurationPath, protector?.name.orEmpty())
            check(result == 0) { "Mihomo 启动失败 · $result" }
            started = true
            if (tun != null) {
                // sing-tun takes ownership of the descriptor and closes it with the listener.
                val fd = tun.descriptor.dup().detachFd()
                val status = NativeCore.startTun(fd, tun.stack, tun.gateway, tun.dns)
                check(status == 0) { "Mihomo TUN 启动失败 · $status" }
            }
            current.value = CoreState.Running("Mihomo ${BuildConfig.MIHOMO_VERSION}")
        } catch (error: Exception) {
            stop()
            current.value = CoreState.Failed(error.message.orEmpty())
            throw error
        }
    }

    override fun stop() {
        if (started) NativeCore.stop()
        protector?.close()
        protector = null
        started = false
        current.value = CoreState.Stopped
    }

    override suspend fun reload() {
        val path = lastConfigurationPath ?: return
        stop()
        start(path, lastTun)
    }
}
