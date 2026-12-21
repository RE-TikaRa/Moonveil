package com.tikara.moonveil.core.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface BackupState {
    data object Idle : BackupState
    data object Creating : BackupState
    data class Created(val path: String) : BackupState
    data class Failed(val message: String) : BackupState
}

class BackupViewModel(
    private val repository: BackupRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state

    fun create() {
        viewModelScope.launch {
            _state.value = BackupState.Creating
            try {
                _state.value = BackupState.Created(repository.createLocalBackup().absolutePath)
            } catch (error: Exception) {
                _state.value = BackupState.Failed(error.message ?: "Backup failed")
            }
        }
    }
}
