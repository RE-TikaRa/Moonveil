package com.tikara.moonveil.core.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import java.io.File
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface BackupState {
    data object Idle : BackupState
    data object Creating : BackupState
    data object Exporting : BackupState
    data object Restoring : BackupState
    data object Uploading : BackupState
    data object Downloading : BackupState
    data class Created(val path: String) : BackupState
    data object Exported : BackupState
    data object Restored : BackupState
    data class RuntimeFailed(val backup: String, val message: String) : BackupState
    data object Synced : BackupState
    data class Failed(val message: String) : BackupState
}

data class WebDavHistory(val url: String, val username: String, val names: List<String>)

class BackupViewModel(
    private val repository: BackupRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state
    private val _history = MutableStateFlow<List<File>>(emptyList())
    val history = _history.asStateFlow()
    private val _remote = MutableStateFlow<WebDavHistory?>(null)
    val remote = _remote.asStateFlow()

    init {
        viewModelScope.launch { refreshHistory() }
    }

    private suspend fun refreshHistory() {
        _history.value = withContext(Dispatchers.IO) { repository.listLocalBackups() }
    }

    private fun perform(busy: BackupState, operation: suspend () -> BackupState) {
        viewModelScope.launch {
            _state.value = busy
            _state.value = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RestoreRuntimeException) {
                BackupState.RuntimeFailed(error.backup, RuntimeLog.redact(error.message.orEmpty()))
            } catch (error: Exception) {
                BackupState.Failed(RuntimeLog.redact(error.message.orEmpty()))
            }
            refreshHistory()
        }
    }

    fun create() = perform(BackupState.Creating) {
        BackupState.Created(repository.createLocalBackup().name)
    }

    fun export(destination: Uri, file: File?) = perform(BackupState.Exporting) {
        repository.exportBackup(file ?: repository.createLocalBackup(), destination)
        BackupState.Exported
    }

    fun restore(source: Uri, settings: Boolean) = perform(BackupState.Restoring) {
        repository.restoreBackup(source, settings)
        BackupState.Restored
    }

    fun restore(file: File, settings: Boolean) = perform(BackupState.Restoring) {
        repository.restore(file, settings)
        BackupState.Restored
    }

    fun autoBackup(enabled: Boolean) = perform(BackupState.Idle) {
        repository.autoBackup(enabled)
        BackupState.Idle
    }

    fun listWebDav(url: String, username: String, password: String) = perform(BackupState.Downloading) {
        _remote.value = null
        _remote.value = WebDavHistory(url, username, repository.history(url, username, password))
        BackupState.Idle
    }

    fun uploadWebDav(url: String, username: String, password: String) = perform(BackupState.Uploading) {
        _remote.value = null
        _remote.value = WebDavHistory(url, username, repository.uploadWebDav(url, username, password))
        BackupState.Synced
    }

    fun downloadWebDav(url: String, username: String, password: String, settings: Boolean) = perform(BackupState.Downloading) {
        repository.downloadWebDav(url, username, password, settings)
        BackupState.Restored
    }
}
