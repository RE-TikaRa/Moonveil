package com.tikara.moonveil.core.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
}
