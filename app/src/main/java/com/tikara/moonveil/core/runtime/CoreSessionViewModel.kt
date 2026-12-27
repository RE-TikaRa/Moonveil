package com.tikara.moonveil.core.runtime

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class CoreSessionViewModel(
    dataStore: DataStore<Preferences>,
) : ViewModel() {
    val status = RuntimeMonitor.status
    val lastRequest: StateFlow<StartRequest?> = CoreSessionStore(dataStore).lastRequest.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )
}
