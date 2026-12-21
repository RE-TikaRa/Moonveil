package com.tikara.moonveil.core.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import com.tikara.moonveil.core.clash.MihomoControllerClient
import org.json.JSONArray
import org.json.JSONObject

class AppSettingsViewModel(
    private val store: AppSettingsStore,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = store.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    fun setTunEnabled(enabled: Boolean) {
        viewModelScope.launch { store.setTunEnabled(enabled) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { store.setNotificationsEnabled(enabled) }
    }

    fun setAutoStartEnabled(enabled: Boolean) {
        viewModelScope.launch { store.setAutoStartEnabled(enabled) }
    }

    fun setController(address: String, secret: String) {
        viewModelScope.launch { store.setController(address, secret) }
    }

    fun setDns(enabled: Boolean, mode: String, nameserver: String) {
        viewModelScope.launch {
            store.setDns(enabled, mode, nameserver)
            val current = store.settings.first()
            val dns = JSONObject()
                .put("enable", enabled)
                .put("enhanced-mode", mode)
                .put("nameserver", JSONArray(nameserver.split(',').map(String::trim).filter(String::isNotBlank)))
            try {
                MihomoControllerClient(current.controllerAddress, current.controllerSecret)
                    .patchConfiguration(JSONObject().put("dns", dns).toString())
            } catch (_: Exception) {
            }
        }
    }
}
