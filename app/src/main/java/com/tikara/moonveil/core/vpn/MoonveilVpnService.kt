package com.tikara.moonveil.core.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.app.NotificationCompat
import com.tikara.moonveil.MainActivity
import com.tikara.moonveil.R
import com.tikara.moonveil.core.clash.clash
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.diagnostics.OperationReport
import com.tikara.moonveil.core.engine.CoreRuntime
import com.tikara.moonveil.core.engine.CoreRuntimeFactory
import com.tikara.moonveil.core.engine.MihomoRuntime
import com.tikara.moonveil.core.engine.TunConfiguration
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.ConfigGenerationPipeline
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSession
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeStatus
import com.tikara.moonveil.core.runtime.RuntimeUpdate
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.runtime.TrafficSample
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.xray.XrayCommandController
import java.io.File
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun PlatformNetworkPolicy.routes(
    includeRoute: (InetAddress, Int) -> Unit,
    excludeRoute: ((InetAddress, Int) -> Unit)?,
) {
    fun route(default: String, vararg local: String) {
        if (!localNetworkBypass) {
            includeRoute(InetAddress.getByName(default), 0)
            return
        }
        val excluded = local.map { InetAddress.getByName(it.substringBefore('/')) to it.substringAfter('/').toInt() }
        if (excludeRoute != null) {
            includeRoute(InetAddress.getByName(default), 0)
            excluded.forEach { (address, length) -> excludeRoute(address, length) }
            return
        }

        // Android 12 accepts only positive routes. Split paths down to each excluded prefix.
        fun include(bytes: ByteArray, length: Int, skips: List<Pair<InetAddress, Int>>) {
            if (skips.isEmpty()) {
                includeRoute(InetAddress.getByAddress(bytes), length)
                return
            }
            if (skips.any { it.second == length }) return
            val offset = length / 8
            val mask = 128 shr (length % 8)
            val (low, high) = skips.partition { (address, _) -> address.address[offset].toInt() and mask == 0 }
            include(bytes, length + 1, low)
            val upper = bytes.copyOf()
            upper[offset] = (upper[offset].toInt() or mask).toByte()
            include(upper, length + 1, high)
        }
        include(InetAddress.getByName(default).address, 0, excluded)
    }

    if (ipv4Enabled) route("0.0.0.0", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16")
    if (ipv6Enabled) route("::", "fc00::/7", "fe80::/10")
    if (localNetworkBypass) {
        for (address in tunDns) if (':' in address) includeRoute(InetAddress.getByName(address), 128)
    }
}

private const val TUN_ENABLED_EXTRA = "tun_enabled"
private const val PROFILE_ID_EXTRA = "profile_id"

class MoonveilVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionStore by lazy { CoreSessionStore(moonveilDataStore) }
    private val pipeline by lazy { ConfigGenerationPipeline(this) }
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var runtime: CoreRuntime? = null
    private var tunnel: TunConfiguration? = null
    private var active: CoreSession? = null
    private var watcher: Job? = null
    private var logs: HttpURLConnection? = null
    private var currentStartId = 0
    private var autoRestart = true

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        serviceScope.launch {
            combine(RuntimeMonitor.status, AppSettingsStore(moonveilDataStore).settings,
                RuntimeMonitor.traffic.subscriptionCount) { status, settings, viewers ->
                autoRestart = settings.autoRestart
                val session = status.session ?: return@combine null
                val state = status.state as? CoreState.Running ?: return@combine null
                val text = if (settings.notificationsEnabled) "${session.name} · ${state.version}"
                else getString(if (session.tunEnabled) R.string.home_runtime_tun else R.string.home_runtime_proxy)
                Triple(session, text, settings.dynamicNotification to (viewers > 0))
            }.distinctUntilChanged().collectLatest { value ->
                if (value == null) return@collectLatest
                val (session, text, traffic) = value
                updateNotification(text)
                val (dynamic, visible) = traffic
                if (dynamic || visible) {
                    var previous: TrafficSample? = null
                    while (true) {
                        if (!getSystemService(android.os.PowerManager::class.java).isInteractive) {
                            previous = null
                            delay(1000)
                            continue
                        }
                        val statistics = try {
                            if (session.coreType == CoreType.Xray) XrayCommandController(File(applicationInfo.nativeLibraryDir),
                                File(session.configurationPath)).dashboard(session.selectors).stats
                            else session.clash().statistics()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: java.io.IOException) {
                            null
                        }
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (statistics != null) {
                            val sample = previous?.next(statistics, now) ?: TrafficSample(statistics, now)
                            previous = sample
                            RuntimeMonitor.traffic.value = sample
                            if (dynamic && sample.uploadRate != null && sample.downloadRate != null) updateNotification(
                                "$text · ↑ ${android.text.format.Formatter.formatFileSize(this@MoonveilVpnService, sample.uploadRate)}/s" +
                                    " ↓ ${android.text.format.Formatter.formatFileSize(this@MoonveilVpnService, sample.downloadRate)}/s",
                                "↑ ${android.text.format.Formatter.formatFileSize(this@MoonveilVpnService, statistics.upload)}" +
                                    " ↓ ${android.text.format.Formatter.formatFileSize(this@MoonveilVpnService, statistics.download)}")
                        }
                        delay(1000)
                    }
                }
            }
        }
        serviceScope.launch {
            RuntimeMonitor.updates.collect { update ->
                commands.trySend {
                    if (update is RuntimeUpdate.Restore) {
                        update.apply(active) { revision ->
                            if (revision == null) stop(currentStartId) else switchTo(update.previous.request, revision)
                        }
                    } else {
                        val session = active ?: return@trySend
                        val revision = update.revisionFor(session) ?: return@trySend
                        val request = if (update is RuntimeUpdate.Profile) session.request.copy(profileId = update.id) else session.request
                        switchTo(request, revision)
                    }
                }
            }
        }
        serviceScope.launch {
            RuntimeLog.open(filesDir)
            try {
                for (command in commands) {
                    try {
                        command()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        reportFailure(error)
                    }
                }
            } finally {
                val session = active
                closeSession()
                if (session != null && RuntimeMonitor.status.value.session === session) RuntimeMonitor.publish(RuntimeStatus())
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action != ACTION_STOP) startForeground(NOTIFICATION_ID, createNotification())
        commands.trySend {
            currentStartId = startId
            if (action == ACTION_STOP) {
                stop(startId)
            } else {
                val request = when (action) {
                    ACTION_START -> StartRequest(requireNotNull(intent.getStringExtra(PROFILE_ID_EXTRA)),
                        intent.getBooleanExtra(TUN_ENABLED_EXTRA, false))
                    ACTION_RELOAD -> active?.request
                    else -> if (AppSettingsStore(moonveilDataStore).settings.first().autoRestart) sessionStore.resumeRequest.first() else null
                }
                if (request == null) stop(startId) else switchTo(request)
            }
        }
        return if (action == ACTION_STOP || !autoRestart) START_NOT_STICKY else START_STICKY
    }

    override fun onRevoke() {
        commands.trySend { stop(currentStartId) }
    }

    override fun onDestroy() {
        commands.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun stop(startId: Int) {
        closeSession()
        sessionStore.stopped()
        RuntimeMonitor.publish(RuntimeStatus())
        stopSelfResult(startId)
    }

    private suspend fun switchTo(request: StartRequest, revision: Long? = null) = OperationReport.record("activation") { report ->
        report.data.put("tun", request.tunEnabled)
        report.stage = "permission"
        val previous = active
        RuntimeMonitor.publish(RuntimeMonitor.status.value.copy(state = CoreState.Starting, error = null))
        if (request.tunEnabled) check(prepare(this) == null) { "请先授权 VPN" }
        report.stage = "recovery"
        com.tikara.moonveil.core.backup.BackupRepository(this).recoverPendingRestore()
        ProfileRepository(this).migrate()
        val selections = sessionStore.selections(request.profileId)
        report.stage = "generate"
        val candidate = pipeline.generate(request, selections, revision)
        report.data.put("core", candidate.coreType.name).put("revision", candidate.revision)
        try {
            val engine = runtime
            if (engine is MihomoRuntime && previous != null && previous.canReload(candidate)) {
                report.stage = "reload"
                stopMonitoring()
                engine.applyConfig(candidate.configurationPath, candidate.providerIdentity)
                monitor(engine, candidate, selections, RuntimeMonitor.status.value.startedAt)
            } else {
                report.stage = "stopPrevious"
                stopRuntime()
                report.stage = "start"
                startRuntime(candidate, selections)
            }
            report.stage = "saveRequest"
            sessionStore.save(request)
        } catch (error: Exception) {
            stopRuntime()
            if (error is CancellationException) throw error
            if (previous != null) {
                try {
                    startRuntime(previous, sessionStore.selections(previous.profileId))
                    report.data.put("previousRestored", true)
                } catch (restore: Exception) {
                    report.data.put("previousRestored", false)
                    stopRuntime()
                    if (restore is CancellationException) throw restore
                    throw IllegalStateException("${error.message} · 恢复失败 · ${restore.message}", error)
                }
            }
            throw error
        } finally {
            if (active !== candidate) pipeline.release(candidate)
            if (previous != null && active !== previous) pipeline.release(previous)
        }
    }

    private suspend fun startRuntime(session: CoreSession, selections: Map<String, String>) {
        val engine = CoreRuntimeFactory(this).create(session)
        runtime = engine
        if (session.tunEnabled) tunnel = establishTun(session, engine)
        engine.start(session.configurationPath, tunnel)
        monitor(engine, session, selections, System.currentTimeMillis())
    }

    private suspend fun monitor(engine: CoreRuntime, session: CoreSession, selections: Map<String, String>, startedAt: Long?) {
        if (session.coreType != CoreType.Xray) {
            val controller = session.clash()
            // Mihomo starts its HTTP listener asynchronously after parsing the configuration.
            val ready = withTimeoutOrNull(5000) {
                var version: String? = null
                while (version == null) {
                    try {
                        version = controller.version()
                    } catch (_: ConnectException) {
                        delay(100)
                    }
                }
                version
            }
            check(ready != null) { "本机控制器未启动" }
            if (selections.isNotEmpty()) {
                for (group in controller.proxyGroups()) {
                    if (group.type != "Selector") continue
                    val target = session.selected(group, selections) ?: continue
                    if (group.now != target) controller.selectProxy(group.name, target)
                }
            }
            if (session.coreType == CoreType.Mihomo) {
                val stream = controller.streamLogs()
                logs = stream
                serviceScope.launch {
                    try {
                        controller.readLogs(stream)
                    } catch (error: Exception) {
                        if (logs === stream) RuntimeLog.append("warning", error.message.orEmpty())
                    } finally {
                        stream.disconnect()
                    }
                }
            }
        } else if (selections.isNotEmpty()) {
            val controller = XrayCommandController(File(applicationInfo.nativeLibraryDir), File(session.configurationPath))
            for (group in controller.dashboard(session.selectors).groups) {
                val target = session.selected(group, selections) ?: continue
                if (group.now != target) controller.select(group.name, target)
            }
        }
        val state = engine.state.value
        check(state is CoreState.Running) { "核心未进入运行状态" }
        active = session
        RuntimeMonitor.publish(RuntimeStatus(state, session, startedAt))
        RuntimeLog.append("info", "${state.version} · ${session.name} · #${session.revision}")
        watcher = serviceScope.launch {
            val failure = engine.state.first { it is CoreState.Failed } as CoreState.Failed
            commands.trySend {
                if (runtime === engine) {
                    closeSession()
                    reportFailure(IllegalStateException(failure.message))
                }
            }
        }
    }

    private suspend fun reportFailure(error: Exception) {
        val message = RuntimeLog.redact(error.message ?: getString(R.string.vpn_service_notification_error))
        RuntimeLog.append("error", message)
        val session = active
        if (session == null) {
            RuntimeMonitor.publish(RuntimeStatus(CoreState.Failed(message), error = message))
            sessionStore.stopped()
            stopSelfResult(currentStartId)
        } else {
            RuntimeMonitor.publish(RuntimeMonitor.status.value.copy(state = requireNotNull(runtime).state.value,
                session = session, error = message))
        }
    }

    private fun closeSession() {
        RuntimeLog.stopRecording()
        val session = active
        try {
            stopRuntime()
        } finally {
            session?.let(pipeline::release)
        }
    }

    private fun stopMonitoring() {
        watcher?.cancel()
        watcher = null
        val stream = logs
        logs = null
        stream?.disconnect()
    }

    private fun stopRuntime() {
        stopMonitoring()
        try {
            runtime?.stop()
        } finally {
            runtime = null
            active = null
            val descriptor = tunnel?.descriptor
            tunnel = null
            descriptor?.close()
        }
    }

    private fun establishTun(session: CoreSession, engine: CoreRuntime): TunConfiguration {
        val policy = session.policy
        val builder = Builder().setSession(getString(R.string.app_name)).setMtu(9000).setMetered(false)
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (policy.allowBypass) builder.allowBypass()
        if (policy.systemProxy) {
            val proxy = if (engine is MihomoRuntime) engine.openSystemProxy()
                else requireNotNull(session.localProxies.firstOrNull { !it.socks }) { "系统代理需要本机 HTTP 或混合入站" }
            val excluded = if (policy.localNetworkBypass) listOf("localhost", "*.local", "127.*", "10.*", "192.168.*", "169.254.*") +
                (16..31).map { "172.$it.*" } else emptyList()
            builder.setHttpProxy(android.net.ProxyInfo.buildDirectProxy(proxy.host, proxy.port, excluded))
        }
        for (prefix in policy.tunAddresses) {
            builder.addAddress(prefix.substringBefore('/'), prefix.substringAfter('/').toInt())
        }
        policy.routes(
            includeRoute = { address, length -> builder.addRoute(address, length) },
            excludeRoute = if (android.os.Build.VERSION.SDK_INT >= 33) {
                { address, length -> builder.excludeRoute(android.net.IpPrefix(address, length)) }
            } else null,
        )
        policy.tunDns.forEach(builder::addDnsServer)
        policy.allowedApplications.forEach(builder::addAllowedApplication)
        policy.disallowedApplications.forEach(builder::addDisallowedApplication)
        return TunConfiguration(
            descriptor = requireNotNull(builder.establish()) { "无法建立 VPN，请检查授权" },
            stack = policy.tunStack,
            gateway = policy.tunAddresses.joinToString(","),
            dns = (if (policy.dnsHijacking) buildList {
                if (policy.ipv4Enabled) add("0.0.0.0")
                if (policy.ipv6Enabled) add("::")
            } else policy.tunDns).joinToString(","),
            allowedApplications = policy.allowedApplications,
            disallowedApplications = policy.disallowedApplications,
        )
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

    private fun updateNotification(message: String, totals: String? = null) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, createNotification(message, totals))
    }

    private fun createNotification(
        text: String = getString(R.string.vpn_service_notification_text),
        totals: String? = null,
    ): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.moonveil_icon)
            .setContentTitle(getString(R.string.vpn_service_notification_title))
            .setContentText(text)
            .setSubText(totals)
            .addAction(
                NotificationCompat.Action(
                    R.drawable.moonveil_icon,
                    getString(R.string.vpn_service_notification_stop),
                    PendingIntent.getService(
                        this,
                        NOTIFICATION_ID,
                        stopIntent(this),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ),
            )
            .setContentIntent(PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            ))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

    companion object {
        internal const val CHANNEL_ID = "moonveil-vpn"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.tikara.moonveil.action.START_VPN"
        const val ACTION_STOP = "com.tikara.moonveil.action.STOP_VPN"
        const val ACTION_RELOAD = "com.tikara.moonveil.action.RELOAD_VPN"

        fun startIntent(context: Context, request: StartRequest): Intent =
            Intent(context, MoonveilVpnService::class.java).setAction(ACTION_START)
                .putExtra(PROFILE_ID_EXTRA, request.profileId)
                .putExtra(TUN_ENABLED_EXTRA, request.tunEnabled)

        fun reloadIntent(context: Context): Intent =
            Intent(context, MoonveilVpnService::class.java).setAction(ACTION_RELOAD)

        fun stopIntent(context: Context): Intent =
            Intent(context, MoonveilVpnService::class.java).setAction(ACTION_STOP)
    }
}
