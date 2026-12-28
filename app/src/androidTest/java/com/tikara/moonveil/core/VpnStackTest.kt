package com.tikara.moonveil.core

import android.net.VpnService
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.DnsDefinition
import com.tikara.moonveil.core.config.DnsServer
import com.tikara.moonveil.core.config.NodeDefinition
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.LogRecordingService
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.vpn.MoonveilVpnService
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

internal suspend fun ConnectivityManager.awaitVpn(previousNetwork: Network?) = withTimeout(10000) {
    callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(network) }
        }
        registerNetworkCallback(NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build(), callback)
        awaitClose { unregisterNetworkCallback(callback) }
    }.first { it != previousNetwork }
}

@RunWith(AndroidJUnit4::class)
class VpnStackTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun mihomoStacksForwardTcpWithPerAppRouting() = runBlocking {
        assertNull("VPN authorization is required", VpnService.prepare(app))
        val store = AppSettingsStore(app.moonveilDataStore)
        val previous = store.settings.first()
        val repository = ConfigRepository(app)
        val sessions = CoreSessionStore(app.moonveilDataStore)
        val last = sessions.lastRequest.first()
        val resume = sessions.resumeRequest.first()
        check(RuntimeMonitor.status.value.session == null) { "Disconnect Moonveil before running VPN tests" }
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val node = NodeDefinition(name = "Local", protocol = NodeProtocol.Http, server = "127.0.0.1", port = server.localPort)
            val outbound = OutboundDefinition.Proxy(name = "Local", nodeId = node.id)
            val document = repository.save(ConfigDocument(name = "VPN stack test", targetCore = CoreType.Mihomo,
                platformPolicy = PlatformNetworkPolicy(allowedApplications = setOf("com.android.shell")),
                nodes = listOf(node), outbounds = listOf(outbound),
                dns = DnsDefinition(servers = listOf(DnsServer(name = "Local", address = "127.0.0.1"))),
                routeRules = listOf(RouteRule(name = "Test", condition = RouteCondition.All(listOf(
                    RouteCondition.Port(80), RouteCondition.Package(app.packageName),
                )), action = RouteAction.Outbound(outbound.id)),
                    RouteRule(name = "Local HTTP", condition = RouteCondition.Port(server.localPort), action = RouteAction.Direct),
                    RouteRule(name = "Block", action = RouteAction.Block))))
            val executor = Executors.newSingleThreadExecutor()
            val recording = android.content.Intent(app, LogRecordingService::class.java)
            check(RuntimeLog.recording.value == null)
            app.startForegroundService(recording)
            val capture = withTimeout(10000) { requireNotNull(RuntimeLog.recording.first { it != null }) }
            try {
                RuntimeLog.append("info", "Before connecting https://example.org/private")
                val stacks = InstrumentationRegistry.getArguments().getString("stacks")?.split(',') ?: listOf("gvisor", "system", "mixed", "mips")
                for (stack in stacks) {
                    val connectivity = app.getSystemService(ConnectivityManager::class.java)
                    val previousNetwork = connectivity.activeNetwork
                    val systemProxy = stack == "gvisor" || stack == "mixed"
                    store.setVpn(true, false, systemProxy, stack)
                    app.startForegroundService(MoonveilVpnService.startIntent(app, StartRequest(document.id, true)))
                    withTimeout(15000) { RuntimeMonitor.status.first { it.session?.policy?.tunStack == stack } }
                    val network = connectivity.awaitVpn(previousNetwork)
                    val before = RuntimeMonitor.status.value
                    val proxy = connectivity.getLinkProperties(network)?.httpProxy
                    assertEquals(systemProxy, proxy != null)
                    app.startService(MoonveilVpnService.reloadIntent(app))
                    val reloaded = withTimeout(15000) {
                        RuntimeMonitor.status.first { it.error != null || it.session != null && it.session !== before.session }
                    }
                    assertNull(reloaded.error)
                    assertEquals(before.startedAt, reloaded.startedAt)
                    assertEquals(network, connectivity.activeNetwork)
                    if (proxy != null) {
                        assertEquals("127.0.0.1", proxy.host)
                        assertEquals(proxy.port, connectivity.getLinkProperties(network)?.httpProxy?.port)
                        assertEquals(emptyList<Any>(), requireNotNull(reloaded.session).localProxies)
                        val endpoint = "127.0.0.1:${server.localPort}"
                        Socket(proxy.host, proxy.port).use { client ->
                            client.soTimeout = 5000
                            client.getOutputStream().write("CONNECT $endpoint HTTP/1.1\r\nHost: $endpoint\r\n\r\n".encodeToByteArray())
                            val input = client.getInputStream().bufferedReader()
                            check(input.readLine().contains("200"))
                            while (!input.readLine().isNullOrEmpty()) {}
                            client.getOutputStream().write(42)
                            server.soTimeout = 5000
                            server.accept().use { peer ->
                                peer.soTimeout = 5000
                                assertEquals(42, peer.getInputStream().read())
                            }
                        }
                    }
                    val response = executor.submit {
                        server.soTimeout = 30000
                        server.accept().use { client ->
                            client.soTimeout = 5000
                            val input = client.getInputStream().bufferedReader()
                            val request = input.readLine()
                            RuntimeLog.append("debug", "$stack proxy request $request")
                            check(request.startsWith("CONNECT ") || request.startsWith("GET "))
                            while (!input.readLine().isNullOrEmpty()) {}
                            if (request.startsWith("CONNECT ")) {
                                client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray())
                                check(input.readLine().startsWith("GET "))
                                while (!input.readLine().isNullOrEmpty()) {}
                            }
                            client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${stack.length}\r\nConnection: close\r\n\r\n$stack".encodeToByteArray())
                            client.getOutputStream().flush()
                        }
                    }
                    val result = Socket().use { client ->
                        client.soTimeout = 5000
                        client.connect(java.net.InetSocketAddress("192.0.2.42", 80), 5000)
                        client.getOutputStream().write("GET / HTTP/1.1\r\nHost: 192.0.2.42\r\nConnection: close\r\n\r\n".encodeToByteArray())
                        response.get(31, TimeUnit.SECONDS)
                        val input = client.getInputStream().bufferedReader()
                        assertEquals(stack, "HTTP/1.1 200 OK", input.readLine())
                        while (!input.readLine().isNullOrEmpty()) {}
                        buildString { repeat(stack.length) { append(input.read().toChar()) } }
                    }
                    assertEquals(stack, stack, result)
                }
            } finally {
                executor.shutdownNow()
                app.startService(MoonveilVpnService.stopIntent(app))
                withTimeout(10000) { RuntimeMonitor.status.first { it.session == null } }
                RuntimeLog.append("info", "After disconnecting")
                app.stopService(recording)
                withTimeout(10000) { RuntimeLog.recording.first { it == null } }
                store.setVpn(previous.dnsHijacking, previous.allowBypass, previous.systemProxy, previous.tunStack)
                if (last != null) {
                    sessions.save(last)
                    if (resume == null) sessions.stopped()
                } else store.setTunEnabled(previous.tunEnabled)
                repository.delete(document.id)
                assertEquals(last, sessions.lastRequest.first())
                assertEquals(resume, sessions.resumeRequest.first())
                val messages = RuntimeLog.read(capture).map { it.message }
                check("Before connecting [URL]" in messages && "After disconnecting" in messages)
                check(capture.delete())
            }
        }
    }
}
