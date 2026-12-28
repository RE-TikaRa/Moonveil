package com.tikara.moonveil.core.runtime

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class CoreSessionViewModel(
    dataStore: DataStore<Preferences>,
) : ViewModel() {
    private val sessions = CoreSessionStore(dataStore)
    val status = RuntimeMonitor.status
    val lastRequest: StateFlow<StartRequest?> = sessions.lastRequest.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    fun choose(id: String) {
        viewModelScope.launch { sessions.choose(id) }
    }
}
