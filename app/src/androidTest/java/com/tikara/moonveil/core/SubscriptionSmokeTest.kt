package com.tikara.moonveil.core

import android.net.ConnectivityManager
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.access.AccessMode
import com.tikara.moonveil.core.access.AppAccessStore
import com.tikara.moonveil.core.clash.clash
import com.tikara.moonveil.core.clash.measureDelays
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.config.parseNativeConfig
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.vpn.MoonveilVpnService
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeNotNull
import org.junit.Test

class SubscriptionSmokeTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext

    private fun report(detail: String) {
        runner.sendStatus(2, Bundle().apply { putString("stream", "\nSubscription $detail\n") })
    }

    private suspend fun start(id: String, tun: Boolean) = withTimeout(60000) {
        val request = StartRequest(id, tun)
        app.startForegroundService(MoonveilVpnService.startIntent(app, request))
        val status = RuntimeMonitor.status.first { it.session?.request == request || it.error != null }
        check(status.error == null)
        requireNotNull(status.session)
    }

    private val target = URL("https://www.gstatic.com/generate_204")

    private fun probe(connection: HttpURLConnection): Int {
        return try {
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.instanceFollowRedirects = false
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    // Opt in with the name of a private cache file. The URL must never appear in runner arguments.
    @Test
    fun importAndConnect() = runBlocking(Dispatchers.IO) {
        val args = InstrumentationRegistry.getArguments()
        val sample = args.getString("subscription")
        assumeNotNull(sample)
        require(requireNotNull(sample).matches(Regex("[A-Za-z0-9_-]+")))
        val source = ConfigSource(File(app.cacheDir, sample).readText().trim())
        check(source.remote && RuntimeMonitor.status.value.session == null)
        check(AppAccessStore(app.moonveilDataStore).settings.first().mode == AccessMode.All)
        val subscriptions = ProfileRepository(app)
        val configs = ConfigRepository(app)
        val sessions = CoreSessionStore(app.moonveilDataStore)
        val previous = sessions.lastRequest.first()
        val settings = AppSettingsStore(app.moonveilDataStore)
        val mode = settings.settings.first().tunEnabled
        val resume = sessions.resumeRequest.first()
        val policy = PlatformNetworkPolicy(allowedApplications = setOf("com.android.shell"))
        val document = subscriptions.profiles.first().singleOrNull { it.source?.location == source.location }
            ?: subscriptions.save(ConfigDocument(name = args.getString("title", "Subscription"), targetCore = CoreType.Mihomo,
                source = source, platformPolicy = policy))
        check(document.platformPolicy == policy)
        subscriptions.update(document)
        val saved = requireNotNull(configs.find(document.id))
        val root = parseNativeConfig(configs.raw(saved), saved.targetCore)
        val nodes = root.objects("proxies")
        val groups = root.objects("proxy-groups")
        report("nodes=${nodes.size} vmess=${nodes.count { it.optString("type") == "vmess" }} ss=${nodes.count { it.optString("type") == "ss" }} groups=${groups.size} rules=${root.getJSONArray("rules").length()}")
        try {
            val session = start(saved.id, false)
            val controller = session.clash()
            val active = controller.proxyGroups()
            val targets = active.flatMap { it.testable }.distinct()
            report("active=${active.size} targets=${targets.size}")
            check(targets.containsAll(nodes.map { it.getString("name") }))
            val delays = ConcurrentHashMap<String, Long>()
            val owners = active.flatMap { it.providers.entries }.associate { it.toPair() }
            measureDelays(targets, { controller.delay(it, owners[it]) }) { name, ms -> delays[name] = ms }
            val reachable = delays.filterValues { it > 0 }
            report("tested=${delays.size} reachable=${reachable.size} minMs=${reachable.values.minOrNull() ?: 0}")
            val group = active.filter { it.type == "Selector" && it.name != "GLOBAL" }
                .maxByOrNull { it.proxies.count(reachable::containsKey) } ?: error("No manual proxy group")
            val candidates = group.proxies.filter(reachable::containsKey).sortedBy { reachable[it] }
            check(candidates.isNotEmpty()) { "No selectable proxy reached the test URL" }
            val selected = candidates.firstOrNull { it != group.now } ?: candidates.first()
            controller.selectProxy(group.name, selected)
            sessions.select(session, group.name, selected)
            check(controller.proxyGroups().single { it.name == group.name }.now == selected)
            val inbound = session.localProxies.first { !it.socks }
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(inbound.host, inbound.port))
            val http = probe(target.openConnection(proxy) as HttpURLConnection)
            report("proxy=$http")
            subscriptions.update(saved)
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val previousNetwork = connectivity.activeNetwork
            val vpn = start(saved.id, true)
            val network = connectivity.awaitVpn(previousNetwork)
            check(vpn.clash().proxyGroups().single { it.name == group.name }.now == selected)
            report("refreshed=true selection=true")
            check(connectivity.activeNetwork == network)
            val code = probe(target.openConnection(Proxy.NO_PROXY) as HttpURLConnection)
            report("vpn=$code")
            check(http == 204 && code == 204)
        } finally {
            app.startService(MoonveilVpnService.stopIntent(app))
            withTimeout(10000) { RuntimeMonitor.status.first { it.session == null } }
            if (previous != null) {
                sessions.save(previous)
                if (resume == null) sessions.stopped()
            } else {
                sessions.forget(saved.id)
                settings.setTunEnabled(mode)
            }
        }
    }
}
