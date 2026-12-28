package com.tikara.moonveil.core.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.tikara.moonveil.BuildConfig
import com.tikara.moonveil.core.clash.NativeCore
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.runtime.LocalProxy
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class DnsNetworks(private val publish: (String) -> Unit) {
    private class Link {
        var priority = Int.MAX_VALUE
        var validated = false
        var losingUntil = 0L
        var servers = ""
    }

    private val links = mutableMapOf<Long, Link>()
    private var current: Pair<Long, String>? = null

    fun capabilities(id: Long, priority: Int, validated: Boolean, now: Long) {
        val link = links.getOrPut(id, ::Link)
        link.priority = priority
        link.validated = validated
        refresh(now)
    }

    fun addresses(id: Long, servers: List<InetAddress>, now: Long) {
        links.getOrPut(id, ::Link).servers = servers.joinToString(",") {
            if (it.address.size == 16) "[${it.hostAddress}]:53" else "${it.hostAddress}:53"
        }
        refresh(now)
    }

    fun losing(id: Long, ttl: Int, now: Long) {
        links[id]?.losingUntil = now + ttl
        refresh(now)
    }

    fun lost(id: Long, now: Long) {
        links.remove(id)
        refresh(now)
    }

    private fun refresh(now: Long) {
        val next = links.entries.filter { it.value.servers.isNotEmpty() }
            .minWithOrNull(compareBy({ it.value.losingUntil > now }, { !it.value.validated }, { it.value.priority }))
            ?.let { it.key to it.value.servers }
        if (next != current) {
            current = next
            publish(next?.second.orEmpty())
        }
    }
}

internal class MihomoRuntime(
    private val storage: File,
    private val service: android.net.VpnService? = null,
    private val providerIdentity: (() -> ByteArray)? = null,
) : CoreRuntime {
    private val current = MutableStateFlow<CoreState>(CoreState.Stopped)
    override val state = current.asStateFlow()
    private var started = false
    private var protector: SocketProtector? = null

    private val connectivity = service?.getSystemService(ConnectivityManager::class.java)
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var timeZoneReceiver: BroadcastReceiver? = null

    private fun observeDns(manager: ConnectivityManager) {
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            private val networks = DnsNetworks { if (networkCallback === this) NativeCore.systemDns(it) }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val priority = when {
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 1
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_USB) -> 2
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> 3
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 4
                    Build.VERSION.SDK_INT >= 35 && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE) -> 5
                    else -> 6
                }
                networks.capabilities(network.networkHandle, priority,
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED), SystemClock.elapsedRealtime())
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                networks.addresses(network.networkHandle, linkProperties.dnsServers, SystemClock.elapsedRealtime())
            }

            override fun onLosing(network: Network, maxMsToLive: Int) {
                networks.losing(network.networkHandle, maxMsToLive, SystemClock.elapsedRealtime())
            }

            override fun onLost(network: Network) {
                networks.lost(network.networkHandle, SystemClock.elapsedRealtime())
            }
        }
        networkCallback = callback
        manager.registerNetworkCallback(request, callback, Handler(Looper.getMainLooper()))
    }

    fun openSystemProxy(): LocalProxy {
        val port = NativeCore.systemProxy(true)
        check(port > 0) { "无法启动 VPN 系统代理端口" }
        return LocalProxy("127.0.0.1", port, socks = false)
    }

    fun applyConfig(configurationPath: String, identity: (() -> ByteArray)?) {
        val cache = File(storage, "mihomo").apply { mkdirs() }
        val key = identity?.invoke()
        val result = try {
            require(key == null || key.isNotEmpty()) { "age 身份文件为空" }
            NativeCore.start(cache.absolutePath, configurationPath, protector?.name.orEmpty(), key)
        } finally {
            key?.fill(0)
        }
        check(result != 4) { "代理集的 age 身份文件无效" }
        check(result == 0) { "Mihomo 加载配置失败 · $result" }
    }

    override suspend fun start(configurationPath: String, tun: TunConfiguration?) {
        check(!started)
        current.value = CoreState.Starting
        try {
            if (tun != null) protector = SocketProtector(requireNotNull(service))
            if (service != null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        NativeCore.timeZone()
                    }
                }
                service.registerReceiver(receiver, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED))
                timeZoneReceiver = receiver
            }
            NativeCore.timeZone()
            connectivity?.let(::observeDns)
            applyConfig(configurationPath, providerIdentity)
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
        timeZoneReceiver?.let {
            service?.unregisterReceiver(it)
            timeZoneReceiver = null
        }
        networkCallback?.let {
            networkCallback = null
            connectivity?.unregisterNetworkCallback(it)
            NativeCore.systemDns("")
        }
        NativeCore.systemProxy(false)
        if (started) NativeCore.stop()
        protector?.close()
        protector = null
        started = false
        current.value = CoreState.Stopped
    }
}
