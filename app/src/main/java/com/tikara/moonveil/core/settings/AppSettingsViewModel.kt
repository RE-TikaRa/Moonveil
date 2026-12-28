package com.tikara.moonveil.core.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow

class AppSettingsViewModel(
    private val store: AppSettingsStore,
) : ViewModel() {
    val settings = store.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    val error = MutableStateFlow<String?>(null)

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
        viewModelScope.launch {
            runCatching {
                val local = AppSettings(controllerAddress = address).localController()
                store.setController("http://$local", secret)
            }.onSuccess { error.value = null }.onFailure { error.value = it.message }
        }
    }

    fun setDns(enabled: Boolean, mode: String, nameserver: String) {
        viewModelScope.launch {
            try {
                store.setDns(enabled, mode, nameserver)
                error.value = null
            } catch (failure: IllegalArgumentException) {
                error.value = failure.message
            } catch (failure: java.io.IOException) {
                error.value = failure.message
            }
        }
    }

    fun setNetwork(ipv4: Boolean, ipv6: Boolean, bypassLan: Boolean) {
        viewModelScope.launch { store.setNetwork(ipv4, ipv6, bypassLan) }
    }

    fun setVpn(dnsHijacking: Boolean, allowBypass: Boolean, systemProxy: Boolean, tunStack: String) {
        viewModelScope.launch { store.setVpn(dnsHijacking, allowBypass, systemProxy, tunStack) }
    }

    fun setTransforms(merge: String, script: String) {
        viewModelScope.launch {
            runCatching { store.setTransforms(merge, script) }
                .onSuccess { error.value = null }.onFailure { error.value = it.message }
        }
    }

    fun setMihomo(changes: Map<String, String?>, saved: () -> Unit = {}) {
        viewModelScope.launch {
            error.value = null
            try {
                store.setMihomo(changes)
                saved()
            } catch (e: java.io.IOException) {
                error.value = e.message
            }
        }
    }

    fun setTheme(theme: String, dynamicColor: Boolean) {
        viewModelScope.launch { store.setTheme(theme, dynamicColor) }
    }

    fun setApplication(autoRestart: Boolean, hideAppIcon: Boolean, hideFromRecents: Boolean, dynamicNotification: Boolean) {
        viewModelScope.launch { store.setApplication(autoRestart, hideAppIcon, hideFromRecents, dynamicNotification) }
    }

    fun setWebDav(url: String, username: String, password: String) {
        viewModelScope.launch { store.setWebDav(url, username, password) }
    }
}
