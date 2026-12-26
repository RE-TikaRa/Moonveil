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

    data object Failed : ProfileOperation
}

class ProfileViewModel(
    private val repository: ProfileRepository,
) : ViewModel() {
    private val _editingContent = MutableStateFlow<String?>(null)
    val editingContent: StateFlow<String?> = _editingContent
    private val _operation = MutableStateFlow<ProfileOperation>(ProfileOperation.Idle)
    val operation: StateFlow<ProfileOperation> = _operation

    val profiles: StateFlow<List<Profile>> = repository.profiles.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    init {
        viewModelScope.launch { repository.scheduleAll() }
    }

    fun save(profile: Profile) {
        viewModelScope.launch {
            repository.save(profile)
        }
    }

    fun delete(profile: Profile) {
        viewModelScope.launch {
            repository.delete(profile)
        }
    }

    fun update(profile: Profile) {
        viewModelScope.launch {
            _operation.value = ProfileOperation.Updating(profile.id)
            try {
                repository.update(profile)
                _operation.value = ProfileOperation.Succeeded
            } catch (_: Exception) {
                _operation.value = ProfileOperation.Failed
            }
        }
    }

    fun clearOperation() {
        _operation.value = ProfileOperation.Idle
    }

    fun readContent(profile: Profile) {
        viewModelScope.launch {
            _editingContent.value = runCatching { repository.readContent(profile) }.getOrNull()
        }
    }

    fun writeContent(profile: Profile, content: String) {
        viewModelScope.launch {
            try {
                repository.writeContent(profile, content)
            } catch (_: Exception) {
            }
            _editingContent.value = null
        }
    }

    fun closeEditor() {
        _editingContent.value = null
    }
}
