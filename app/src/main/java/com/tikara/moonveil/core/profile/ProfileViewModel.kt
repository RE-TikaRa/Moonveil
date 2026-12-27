package com.tikara.moonveil.core.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ProfileOperation {
    data class Updating(val id: String, val index: Int, val total: Int) : ProfileOperation
    data class Finished(val failed: Int) : ProfileOperation
    data class Failed(val detail: String) : ProfileOperation
}

internal suspend fun updateProfiles(
    profiles: List<ConfigDocument>,
    update: suspend (Int, ConfigDocument) -> Unit,
): Map<String, String> = buildMap {
    for ((index, profile) in profiles.withIndex()) {
        try {
            update(index, profile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            put(profile.id, RuntimeLog.redact(error.message.orEmpty()))
        }
    }
}

class ProfileViewModel(
    private val repository: ProfileRepository,
) : ViewModel() {
    private val refreshLock = Mutex()
    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())
    val failures: StateFlow<Map<String, String>> = _failures
    private val _editingContent = MutableStateFlow<Pair<ConfigDocument, String>?>(null)
    val editingContent: StateFlow<Pair<ConfigDocument, String>?> = _editingContent
    private val _operation = MutableStateFlow<ProfileOperation?>(null)
    val operation: StateFlow<ProfileOperation?> = _operation

    init {
        perform { repository.scheduleAll() }
    }

    fun save(profile: ConfigDocument, ready: (String) -> Unit = {}) = perform {
        val saved = repository.save(profile)
        if (saved.nativeSnapshotId != null || refresh(listOf(saved))) ready(saved.id)
    }

    fun delete(profile: ConfigDocument) = perform {
        repository.delete(profile)
        _failures.value -= profile.id
    }

    fun update(profiles: List<ConfigDocument>) = perform { refresh(profiles) }

    private suspend fun refresh(profiles: List<ConfigDocument>) = refreshLock.withLock {
        val errors = updateProfiles(profiles) { index, profile ->
            _operation.value = ProfileOperation.Updating(profile.id, index + 1, profiles.size)
            _failures.value -= profile.id
            repository.update(profile)
        }
        _failures.value += errors
        _operation.value = ProfileOperation.Finished(errors.size)
        errors.isEmpty()
    }

    private fun perform(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _operation.value = ProfileOperation.Failed(RuntimeLog.redact(error.message.orEmpty()))
            }
        }
    }

    fun clearOperation() {
        _operation.value = null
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
