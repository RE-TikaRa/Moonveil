package com.tikara.moonveil.core.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tikara.moonveil.core.model.Profile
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
    private val _editingContent = MutableStateFlow<Pair<Profile, String>?>(null)
    val editingContent: StateFlow<Pair<Profile, String>?> = _editingContent
    private val _operation = MutableStateFlow<ProfileOperation>(ProfileOperation.Idle)
    val operation: StateFlow<ProfileOperation> = _operation

    val profiles: StateFlow<List<Profile>> = repository.profiles.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    init {
        perform { repository.scheduleAll() }
    }

    fun save(profile: Profile) = perform {
        repository.save(profile)
        if (profile.snapshotId == null) refresh(profile)
    }

    fun delete(profile: Profile) = perform { repository.delete(profile) }

    fun update(profile: Profile) = perform { refresh(profile) }

    private suspend fun refresh(profile: Profile) {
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

    fun readContent(profile: Profile) = perform {
        _editingContent.value = profile to repository.readContent(profile)
    }

    fun writeContent(content: String) = perform {
        val original = requireNotNull(_editingContent.value).first
        repository.writeContent(original, content)
        _editingContent.value = null
    }

    fun closeEditor() {
        _editingContent.value = null
    }
}
