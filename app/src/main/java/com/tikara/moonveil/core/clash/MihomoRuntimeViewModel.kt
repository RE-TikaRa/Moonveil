package com.tikara.moonveil.core.clash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tikara.moonveil.core.settings.AppSettings
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo
import com.tikara.moonveil.core.model.ProviderInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MihomoRuntimeState(
    val loading: Boolean = false,
    val groups: List<ProxyGroup> = emptyList(),
    val rules: List<RuleInfo> = emptyList(),
    val connections: List<ConnectionInfo> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val providers: List<ProviderInfo> = emptyList(),
    val error: String? = null,
)

class MihomoRuntimeViewModel(
    private val settingsStore: AppSettingsStore,
) : ViewModel() {
    private val _state = MutableStateFlow(MihomoRuntimeState())
    val state: StateFlow<MihomoRuntimeState> = _state.asStateFlow()

    private val settings = settingsStore.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings(),
    )

    private fun controller(): MihomoController = MihomoControllerClient(
        baseUrl = settings.value.controllerAddress,
        secret = settings.value.controllerSecret,
    )

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            runCatching {
                val activeController = controller()
                val groups = activeController.proxyGroups()
                val rules = activeController.rules()
                val connections = activeController.connections()
                val logs = activeController.logs()
                val providers = activeController.providers()
                _state.value = MihomoRuntimeState(
                    groups = groups,
                    rules = rules,
                    connections = connections,
                    logs = logs,
                    providers = providers,
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    loading = false,
                    error = error.message ?: "Mihomo Controller unavailable",
                )
            }
        }
    }

    fun selectProxy(group: String, proxy: String) {
        viewModelScope.launch {
            runCatching { controller().selectProxy(group, proxy) }
                .onSuccess { refresh() }
                .onFailure { error ->
                    _state.value = _state.value.copy(
                        error = error.message ?: "Unable to select proxy",
                    )
                }
        }
    }

    fun setMode(mode: String) {
        viewModelScope.launch {
            runCatching { controller().setMode(mode) }
                .onSuccess { refresh() }
                .onFailure { error ->
                    _state.value = _state.value.copy(
                        error = error.message ?: "Unable to change proxy mode",
                    )
                }
        }
    }

    fun closeConnection(id: String) {
        viewModelScope.launch {
            runCatching { controller().closeConnection(id) }
                .onSuccess { refresh() }
                .onFailure { error ->
                    _state.value = _state.value.copy(
                        error = error.message ?: "Unable to close connection",
                    )
                }
        }
    }

    fun updateProvider(type: String, name: String) {
        viewModelScope.launch {
            runCatching { controller().updateProvider(type, name) }
                .onSuccess { refresh() }
                .onFailure { error ->
                    _state.value = _state.value.copy(error = error.message ?: "Unable to update provider")
                }
        }
    }
}
