package com.tikara.moonveil.core.clash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.CoreStatistics
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.ProviderInfo
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo
import com.tikara.moonveil.core.runtime.CoreSession
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.ProxyLayout
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.xray.XrayCommandController
import java.io.File
import java.io.IOException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

enum class RuntimePage { Groups, Connections, Rules, Providers }

data class MihomoRuntimeState(
    val core: CoreType? = null,
    val loading: Boolean = false,
    val groups: List<ProxyGroup> = emptyList(),
    val mode: String? = null,
    val modes: List<String> = emptyList(),
    val labels: Map<String, String> = emptyMap(),
    val rules: List<RuleInfo> = emptyList(),
    val connections: List<ConnectionInfo> = emptyList(),
    val statistics: CoreStatistics = CoreStatistics(),
    val providers: List<ProviderInfo> = emptyList(),
    val updatingProvider: ProviderInfo? = null,
    val providerErrors: Map<Pair<String, String>, String> = emptyMap(),
    val error: String? = null,
    val testing: Set<String> = emptySet(),
    val tested: Map<String, Long> = emptyMap(),
) {
    val testTotal get() = testing.size + tested.size

    internal fun failedProxies(targets: Collection<String>) =
        tested.filter { (name, delay) -> delay < 0 && name in targets }.keys.toList()

    internal fun visibleGroups(selectorsOnly: Boolean): List<ProxyGroup> {
        if (core != CoreType.Mihomo) return groups
        if (mode.equals("direct", true)) return emptyList()
        val global = groups.find { it.name == "GLOBAL" }
        // The controller's object keys are alphabetical. GLOBAL lists members in configuration order.
        val order = global?.proxies.orEmpty().withIndex().associate { it.value to it.index }
        return groups.filter {
            !it.hidden && (it !== global || mode.equals("global", true)) && (!selectorsOnly || it.type == "Selector")
        }.sortedBy { if (it === global) -1 else order[it.name] ?: Int.MAX_VALUE }
    }
}

class MihomoRuntimeViewModel(private val libraries: File, private val sessions: CoreSessionStore) : ViewModel() {
    private val current = MutableStateFlow(MihomoRuntimeState())
    val state = current.asStateFlow()
    val logs = RuntimeLog.entries
    val status = RuntimeMonitor.status
    val layout = sessions.layout.distinctUntilChanged()
    private var page: RuntimePage? = null
    private var refreshJob: Job? = null
    private var delayJob: Job? = null
    private var providerJob: Job? = null

    init {
        viewModelScope.launch {
            RuntimeMonitor.status.map { it.session }.distinctUntilChanged().collect { session ->
                refreshJob?.cancel()
                delayJob?.cancel()
                providerJob?.cancel()
                current.value = MihomoRuntimeState(core = session?.coreType, labels = session?.labels.orEmpty())
                if (session != null) refresh()
            }
        }
    }

    fun setLayout(layout: ProxyLayout) {
        val session = status.value.session ?: return
        viewModelScope.launch { sessions.setLayout(session.profileId, layout) }
    }

    fun show(section: RuntimePage) {
        page = section
        refresh()
    }

    fun refresh() {
        val section = page ?: return
        refreshJob?.cancel()
        refreshJob = perform { session ->
            current.update { it.copy(loading = true, error = null) }
            val result = if (session.coreType == CoreType.Xray) {
                if (section == RuntimePage.Providers) {
                    current.value.copy(providers = emptyList())
                } else {
                    val snapshot = xray(session).dashboard(session.selectors)
                    val rules = snapshot.rules.map { rule ->
                        val label = session.labels[rule.payload.substringBeforeLast('-', "")] ?: session.labels[rule.payload]
                        rule.copy(payload = label ?: rule.payload, policy = session.labels[rule.policy] ?: rule.policy)
                    }
                    current.value.copy(groups = snapshot.groups, rules = rules, statistics = snapshot.stats)
                }
            } else {
                val client = session.clash()
                when (section) {
                    RuntimePage.Groups -> {
                        val config = JSONObject(client.currentConfiguration())
                        val modes = if (session.coreType == CoreType.SingBox) {
                            val list = config.getJSONArray("mode-list")
                            List(list.length()) { list.getString(it) }
                        } else listOf("rule", "global", "direct")
                        current.value.copy(groups = client.proxyGroups(), mode = config.optString("mode"), modes = modes)
                    }
                    RuntimePage.Rules -> current.value.copy(rules = client.rules())
                    RuntimePage.Connections -> {
                        val (statistics, connections) = client.connectionSnapshot()
                        current.value.copy(connections = connections, statistics = statistics)
                    }
                    RuntimePage.Providers -> current.value.copy(
                        providers = if (session.coreType == CoreType.Mihomo) client.providers().filter(ProviderInfo::updatable) else emptyList(),
                    )
                }
            }
            if (RuntimeMonitor.status.value.session == session && section == page) {
                current.update { state ->
                    result.copy(core = session.coreType, loading = false, testing = state.testing,
                        updatingProvider = state.updatingProvider, providerErrors = state.providerErrors,
                        tested = state.tested,
                        groups = result.groups.map { group ->
                            group.copy(delays = state.groups.find { it.name == group.name }?.delays.orEmpty() + group.delays)
                        })
                }
            }
        }
    }

    fun selectProxy(group: String, proxy: String) = change { session ->
        if (session.coreType == CoreType.Xray) xray(session).select(group, proxy)
        else session.clash().selectProxy(group, proxy)
        if (RuntimeMonitor.status.value.session === session) sessions.select(session, group, proxy)
    }

    fun testDelays(proxies: List<String>, group: ProxyGroup? = null) {
        if (delayJob?.isActive == true) return
        val session = RuntimeMonitor.status.value.session ?: return
        val targets = proxies.distinct()
        if (targets.isEmpty() || session.coreType == CoreType.Xray) return
        current.update { it.copy(testing = targets.toSet(), tested = emptyMap(), error = null) }
        val client = session.clash()
        val owners = current.value.groups.flatMap { it.providers.entries }.associate { it.toPair() }
        delayJob = perform {
            try {
                fun record(proxy: String, delay: Long) {
                    if (RuntimeMonitor.status.value.session === session) current.update { state ->
                        state.copy(testing = state.testing - proxy, tested = state.tested + (proxy to delay),
                            groups = state.groups.map { item ->
                                if (proxy in item.proxies && (group == null || item.name == group.name)) {
                                    item.copy(delays = item.delays + (proxy to delay))
                                } else item
                            })
                    }
                }
                if (group != null && session.coreType == CoreType.Mihomo) {
                    client.checkGroup(group).forEach { (name, ms) -> record(name, ms) }
                } else {
                    measureDelays(targets, { client.delay(it, owners[it], group) }, ::record)
                }
            } finally {
                if (RuntimeMonitor.status.value.session === session) current.update { it.copy(testing = emptySet()) }
            }
        }
    }

    fun cancelTests() { delayJob?.cancel() }

    fun setMode(mode: String) = change { it.clash().setMode(mode) }
    fun closeConnection(id: String) = change { it.clash().closeConnection(id) }
    fun closeAll() = change { it.clash().closeAll() }
    fun updateProviders(providers: List<ProviderInfo>) {
        if (providerJob?.isActive == true) return
        providerJob = perform { session ->
            val client = session.clash()
            for (provider in providers) {
                if (status.value.session !== session) return@perform
                val key = provider.type to provider.name
                current.update { it.copy(updatingProvider = provider, providerErrors = it.providerErrors - key) }
                try {
                    client.updateProvider(provider.type, provider.name)
                } catch (error: IOException) {
                    if (status.value.session !== session) return@perform
                    val message = RuntimeLog.redact(error.message.orEmpty())
                    current.update { it.copy(providerErrors = it.providerErrors + (key to message)) }
                } finally {
                    if (status.value.session === session) current.update { it.copy(updatingProvider = null) }
                }
            }
            if (status.value.session === session && page == RuntimePage.Providers) refresh()
        }
    }
    fun restartLogger() = change { xray(it).restartLogger() }

    private fun change(operation: suspend (CoreSession) -> Unit) {
        perform { session ->
            operation(session)
            if (RuntimeMonitor.status.value.session == session) refresh()
        }
    }

    private fun perform(operation: suspend (CoreSession) -> Unit): Job = viewModelScope.launch {
        val session = RuntimeMonitor.status.value.session ?: return@launch
        try {
            operation(session)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (RuntimeMonitor.status.value.session == session) {
                current.update { it.copy(loading = false, error = RuntimeLog.redact(error.message.orEmpty())) }
            }
        }
    }

    private fun xray(session: CoreSession) = XrayCommandController(libraries, File(session.configurationPath))
}

internal suspend fun measureDelays(
    proxies: List<String>,
    measure: suspend (String) -> Long,
    result: (String, Long) -> Unit,
) = coroutineScope {
    val permits = Semaphore(4)
    proxies.distinct().forEach { proxy ->
        launch {
            permits.withPermit {
                val delay = try {
                    measure(proxy)
                } catch (error: IOException) {
                    -1L
                }
                result(proxy, delay.takeIf { it > 0 } ?: -1L)
            }
        }
    }
}

internal fun CoreSession.clash(): MihomoControllerClient {
    check(coreType != CoreType.Xray) { "Xray 使用 gRPC 控制接口" }
    return MihomoControllerClient("http://$controllerAddress", controllerSecret, coreType,
        healthChecks = healthChecks, subtitlePattern = subtitlePattern)
}
