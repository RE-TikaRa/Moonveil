package com.tikara.moonveil.core.access

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AppAccessViewModel(private val store: AppAccessStore) : ViewModel() {
    val settings: StateFlow<AppAccessSettings> = store.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppAccessSettings(),
    )

    fun setMode(mode: AccessMode) {
        viewModelScope.launch { store.setMode(mode) }
    }

    fun setPackages(packages: Set<String>) {
        viewModelScope.launch { store.setPackages(packages) }
    }
}
