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
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.xray.XrayCommandController
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val error: String? = null,
)

class MihomoRuntimeViewModel(private val libraries: File, private val sessions: CoreSessionStore) : ViewModel() {
    private val current = MutableStateFlow(MihomoRuntimeState())
    val state = current.asStateFlow()
    val logs = RuntimeLog.entries
    val status = RuntimeMonitor.status
    private var page: RuntimePage? = null
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            RuntimeMonitor.status.map { it.session }.distinctUntilChanged().collect { session ->
                refreshJob?.cancel()
                current.value = MihomoRuntimeState(core = session?.coreType, labels = session?.labels.orEmpty())
                if (session != null) refresh()
            }
        }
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
                        providers = if (session.coreType == CoreType.Mihomo) client.providers() else emptyList(),
                    )
                }
            }
            if (RuntimeMonitor.status.value.session == session && section == page) {
                current.value = result.copy(core = session.coreType, loading = false)
            }
        }
    }

    fun selectProxy(group: String, proxy: String) = change { session ->
        if (session.coreType == CoreType.Xray) xray(session).select(group, proxy)
        else session.clash().selectProxy(group, proxy)
        if (RuntimeMonitor.status.value.session === session) sessions.select(session, group, proxy)
    }

    fun testDelay(group: String, proxy: String) {
        perform { session ->
            val delay = session.clash().delay(proxy)
            if (RuntimeMonitor.status.value.session == session) {
                current.update { state ->
                    state.copy(groups = state.groups.map {
                        if (it.name == group) it.copy(delays = it.delays + (proxy to delay)) else it
                    }, error = null)
                }
            }
        }
    }

    fun setMode(mode: String) = change { it.clash().setMode(mode) }
    fun closeConnection(id: String) = change { it.clash().closeConnection(id) }
    fun closeAll() = change { it.clash().closeAll() }
    fun updateProvider(type: String, name: String) = change { it.clash().updateProvider(type, name) }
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

internal fun CoreSession.clash(): MihomoControllerClient {
    check(coreType != CoreType.Xray) { "Xray 使用 gRPC 控制接口" }
    return MihomoControllerClient("http://$controllerAddress", controllerSecret, coreType)
}
