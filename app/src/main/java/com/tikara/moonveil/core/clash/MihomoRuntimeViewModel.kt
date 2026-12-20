package com.tikara.moonveil.core.clash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MihomoRuntimeState(
    val loading: Boolean = false,
    val groups: List<ProxyGroup> = emptyList(),
    val rules: List<RuleInfo> = emptyList(),
    val connections: List<ConnectionInfo> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val error: String? = null,
)

class MihomoRuntimeViewModel(
    private val controller: MihomoController,
) : ViewModel() {
    private val _state = MutableStateFlow(MihomoRuntimeState())
    val state: StateFlow<MihomoRuntimeState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            runCatching {
                val groups = controller.proxyGroups()
                val rules = controller.rules()
                val connections = controller.connections()
                val logs = controller.logs()
                _state.value = MihomoRuntimeState(
                    groups = groups,
                    rules = rules,
                    connections = connections,
                    logs = logs,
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
            runCatching { controller.selectProxy(group, proxy) }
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
            runCatching { controller.setMode(mode) }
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
            runCatching { controller.closeConnection(id) }
                .onSuccess { refresh() }
                .onFailure { error ->
                    _state.value = _state.value.copy(
                        error = error.message ?: "Unable to close connection",
                    )
                }
        }
    }
}
