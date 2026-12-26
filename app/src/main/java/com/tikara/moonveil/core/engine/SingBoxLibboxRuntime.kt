package com.tikara.moonveil.core.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.system.OsConstants
import com.tikara.moonveil.BuildConfig
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.vpn.MoonveilVpnService
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import java.io.File
import java.net.InetSocketAddress
import java.net.NetworkInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.nekohasekai.libbox.NetworkInterface as BoxNetwork

internal object LibboxEnvironment {
    private var initialized = false

    @Synchronized
    fun setup(context: Context) {
        if (initialized) return
        go.Seq.setContext(context.applicationContext)
        val home = File(context.filesDir, "sing-box").apply { mkdirs() }
        Libbox.setup(SetupOptions().apply {
            basePath = home.absolutePath
            workingPath = home.absolutePath
            tempPath = context.cacheDir.absolutePath
            fixAndroidStack = true
            logMaxLines = 500
            appVersion = BuildConfig.VERSION_NAME
            appMarketingVersion = "Moonveil"
            crashReportSource = "libbox"
        })
        check(Libbox.version().removePrefix("v") == BuildConfig.SINGBOX_VERSION.removePrefix("v")) {
            "libbox 内核版本不匹配 · ${Libbox.version()}"
        }
        initialized = true
    }
}

internal class SingBoxLibboxRuntime(private val service: VpnService) : CoreRuntime, CommandServerHandler {
    override val type = CoreType.SingBox
    override val supportsTun = true
    private val current = MutableStateFlow<CoreState>(CoreState.Stopped)
    override val state = current.asStateFlow()
    private var server: CommandServer? = null
    private var client: CommandClient? = null
    private var platform: AndroidPlatform? = null
    private lateinit var path: String
    private var tunnel: TunConfiguration? = null

    override suspend fun start(configurationPath: String, tun: TunConfiguration?) {
        check(server == null)
        current.value = CoreState.Starting
        path = configurationPath
        tunnel = tun
        try {
            LibboxEnvironment.setup(service)
            val bridge = AndroidPlatform(service, tun)
            platform = bridge
            val instance = Libbox.newCommandServer(this, bridge)
            server = instance
            instance.start()
            reload()
            val reader = Libbox.newCommandClient(BoxLogs(), CommandClientOptions().apply {
                addCommand(Libbox.CommandLog)
            })
            client = reader
            reader.connect()
            current.value = CoreState.Running("sing-box ${Libbox.version()}")
        } catch (error: Exception) {
            stop()
            current.value = CoreState.Failed(error.message.orEmpty())
            throw error
        }
    }

    override suspend fun reload() {
        val config = File(path).readText()
        check(Libbox.hasTunInbound(config) == (tunnel != null)) { "sing-box 入站与 VPN 授权模式不一致" }
        val options = OverrideOptions().apply {
            includePackage = BoxStrings(tunnel?.allowedApplications.orEmpty())
            excludePackage = BoxStrings(tunnel?.disallowedApplications.orEmpty())
        }
        requireNotNull(server).startOrReloadService(config, options)
    }

    override fun stop() {
        try {
            client?.disconnect()
        } catch (error: Exception) {
            RuntimeLog.append("warning", error.message.orEmpty())
        } finally {
            client = null
        }
        try {
            server?.closeService()
        } catch (error: Exception) {
            RuntimeLog.append("warning", error.message.orEmpty())
        } finally {
            server?.close()
            server = null
            platform?.closeMonitor()
            platform = null
            tunnel = null
            current.value = CoreState.Stopped
        }
    }

    override fun serviceReload() { service.startService(MoonveilVpnService.reloadIntent(service)) }
    override fun serviceStop() { service.startService(MoonveilVpnService.stopIntent(service)) }
    override fun writeDebugMessage(message: String) = RuntimeLog.append("debug", message)
    override fun getSystemProxyStatus() = SystemProxyStatus()
    override fun connectSSHAgent(): Int = throw UnsupportedOperationException()
    override fun setSystemProxyEnabled(enabled: Boolean) = Unit
    override fun triggerNativeCrash() = Unit
}

private class BoxStrings(values: Collection<String>) : StringIterator {
    private val items = values.iterator()
    private val count = values.size
    override fun hasNext() = items.hasNext()
    override fun len() = count
    override fun next() = items.next()
}

private class AndroidPlatform(
    private val service: VpnService,
    private val tun: TunConfiguration?,
) : PlatformInterface {
    private val connectivity = service.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var monitorThread: HandlerThread? = null

    override fun usePlatformAutoDetectInterfaceControl() = tun != null
    override fun autoDetectInterfaceControl(fd: Int) {
        check(service.protect(fd)) { "无法保护 sing-box 出站套接字" }
    }

    override fun openTun(options: TunOptions): Int {
        val active = requireNotNull(tun) { "需要先授权 VPN" }
        check(options.getMTU() == 9000) { "TUN MTU 与 Android 接口不一致" }
        return active.descriptor.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val uid = connectivity.getConnectionOwnerUid(
            ipProtocol, InetSocketAddress(sourceAddress, sourcePort), InetSocketAddress(destinationAddress, destinationPort),
        )
        check(uid != Process.INVALID_UID) { "找不到连接所属应用" }
        val packages = service.packageManager.getPackagesForUid(uid).orEmpty().toList()
        return ConnectionOwner().apply {
            userId = uid
            userName = packages.firstOrNull().orEmpty()
            setAndroidPackageNames(BoxStrings(packages))
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        closeMonitor()
        // The app's default network can be the VPN itself.
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val monitor = object : ConnectivityManager.NetworkCallback() {
            private var metered = false

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val name = linkProperties.interfaceName ?: return
                val index = NetworkInterface.getByName(name)?.index ?: return
                listener.updateDefaultInterface(name, index, metered, false)
            }
            override fun onLost(network: Network) {
                listener.updateDefaultInterface("", -1, false, false)
            }
        }
        val thread = HandlerThread("sing-box network").apply { start() }
        monitorThread = thread
        connectivity.registerBestMatchingNetworkCallback(request, monitor, Handler(thread.looper))
        callback = monitor
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = closeMonitor()

    fun closeMonitor() {
        callback?.let(connectivity::unregisterNetworkCallback)
        callback = null
        monitorThread?.quitSafely()
        monitorThread = null
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val network = connectivity.activeNetwork
        val link = connectivity.getLinkProperties(network)
        val caps = connectivity.getNetworkCapabilities(network)
        val entries = NetworkInterface.getNetworkInterfaces().toList().map { device ->
            val active = link?.interfaceName == device.name
            BoxNetwork().apply {
                name = device.name
                index = device.index
                setMTU(device.mtu)
                addresses = BoxStrings(device.interfaceAddresses.map {
                    "${it.address.hostAddress?.substringBefore('%')}/${it.networkPrefixLength}"
                })
                flags = if (device.isUp) OsConstants.IFF_UP or OsConstants.IFF_RUNNING else 0
                if (device.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
                if (device.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
                metered = active && connectivity.isActiveNetworkMetered
                type = when {
                    !active -> Libbox.InterfaceTypeOther
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> Libbox.InterfaceTypeWIFI
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> Libbox.InterfaceTypeCellular
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                val properties = link?.takeIf { active }
                setDNSServer(BoxStrings(properties?.dnsServers.orEmpty().mapNotNull { it.hostAddress }))
                gateway = BoxStrings(properties?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress })
            }
        }.iterator()
        return object : NetworkInterfaceIterator {
            override fun hasNext() = entries.hasNext()
            override fun next() = entries.next()
        }
    }

    override fun cancelNotification(identifier: String, typeID: Int) = Unit
    override fun checkPlatformShell() = throw UnsupportedOperationException()
    override fun clearDNSCache() = Unit
    override fun closeNeighborMonitor(listener: NeighborUpdateListener) = Unit
    override fun createBridge(options: BridgeOptions) = throw UnsupportedOperationException()
    override fun includeAllNetworks() = false
    override fun localDNSTransport() = null
    override fun lookupSFTPServer() = throw UnsupportedOperationException()
    override fun lookupUser(username: String) = throw UnsupportedOperationException()
    override fun openShellSession(user: PlatformUser, command: String, environ: StringIterator, term: String, rows: Int, cols: Int) =
        throw UnsupportedOperationException()
    override fun readSystemSSHHostKey() = throw UnsupportedOperationException()
    override fun readWIFIState() = null
    override fun registerMyInterface(name: String) = Unit
    override fun sendNotification(notification: Notification) = RuntimeLog.append("info", notification.title)
    override fun startNeighborMonitor(listener: NeighborUpdateListener) = throw UnsupportedOperationException()
    override fun tailscaleHostname() = ""
    override fun underAppStore() = false
    override fun underNetworkExtension() = false
    override fun usePlatformBridge() = false
    override fun usePlatformShell() = false
}

private class BoxLogs : CommandClientHandler {
    override fun writeLogs(messageList: LogIterator) {
        while (messageList.hasNext()) {
            val entry = messageList.next()
            val level = when (entry.level) {
                0, 1, 2 -> "error"
                3 -> "warning"
                4 -> "info"
                else -> "debug"
            }
            RuntimeLog.append(level, entry.message)
        }
    }

    override fun connected() = Unit
    override fun disconnected(message: String) {
        if (message.isNotBlank()) RuntimeLog.append("warning", message)
    }
    override fun clearLogs() = Unit
    override fun initializeClashMode(modeList: StringIterator, currentMode: String) = Unit
    override fun setDefaultLogLevel(level: Int) = Unit
    override fun updateClashMode(newMode: String) = Unit
    override fun writeConnectionEvents(events: ConnectionEvents) = Unit
    override fun writeGroups(message: OutboundGroupIterator) = Unit
    override fun writeOutbounds(message: OutboundGroupItemIterator) = Unit
    override fun writeStatus(message: StatusMessage) = Unit
}
