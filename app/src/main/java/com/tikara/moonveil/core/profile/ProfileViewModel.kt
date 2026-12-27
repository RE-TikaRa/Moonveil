package com.tikara.moonveil.core.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tikara.moonveil.core.config.ConfigDocument
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface ProfileOperation {
    data object Idle : ProfileOperation

    data class Updating(val id: String) : ProfileOperation

    data object Succeeded : ProfileOperation

    data class Failed(val detail: String) : ProfileOperation
}

class ProfileViewModel(
    private val repository: ProfileRepository,
) : ViewModel() {
    private val _editingContent = MutableStateFlow<Pair<ConfigDocument, String>?>(null)
    val editingContent: StateFlow<Pair<ConfigDocument, String>?> = _editingContent
    private val _operation = MutableStateFlow<ProfileOperation>(ProfileOperation.Idle)
    val operation: StateFlow<ProfileOperation> = _operation

    val profiles: StateFlow<List<ConfigDocument>> = repository.profiles.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    init {
        perform { repository.scheduleAll() }
    }

    fun save(profile: ConfigDocument, ready: (String) -> Unit = {}) = perform {
        val saved = repository.save(profile)
        if (saved.nativeSnapshotId == null) refresh(saved)
        ready(profile.id)
    }

    fun delete(profile: ConfigDocument) = perform { repository.delete(profile) }

    fun update(profile: ConfigDocument) = perform { refresh(profile) }

    private suspend fun refresh(profile: ConfigDocument) {
        _operation.value = ProfileOperation.Updating(profile.id)
        repository.update(profile)
        _operation.value = ProfileOperation.Succeeded
    }

    private fun perform(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _operation.value = ProfileOperation.Failed(com.tikara.moonveil.core.runtime.RuntimeLog.redact(error.message.orEmpty()))
            }
        }
    }

    fun clearOperation() {
        _operation.value = ProfileOperation.Idle
    }

    fun readContent(profile: ConfigDocument) = perform {
        _editingContent.value = profile to repository.readContent(profile)
    }

    suspend fun writeContent(content: String) {
        repository.saveContent(requireNotNull(_editingContent.value).first, content, "editor")
    }

    fun closeEditor() {
        _editingContent.value = null
    }
}
