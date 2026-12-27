package com.tikara.moonveil.core.resource

import androidx.lifecycle.ViewModel
import com.tikara.moonveil.core.config.ManagedResourceRevisionEntity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.content.Context
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ResourceViewModel(
    private val repository: ResourceRepository,
) : ViewModel() {
    val resources: StateFlow<List<ManagedResource>> = repository.resources.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    val revisions = repository::revisions
    val importing = MutableStateFlow<String?>(null)

    fun importGeo(type: String, uri: android.net.Uri) = perform {
        importing.value = type
        try {
            repository.importGeo(type, uri)
        } finally {
            importing.value = null
        }
    }

    fun save(kind: ResourceKind, name: String, type: String, url: String, interval: Long, headers: String) = perform {
        val options = if (headers.isBlank()) emptyMap() else org.json.JSONObject(headers).let { fields ->
            fields.keys().asSequence().associateWith { fields.getString(it) }
        }
        repository.save(ManagedResource(kind = kind, name = name, type = type, url = url,
            updateIntervalMinutes = interval, headers = options))
    }

    fun refresh(resource: ManagedResource) = perform { repository.refresh(resource) }

    fun restore(resource: ManagedResource, revision: ManagedResourceRevisionEntity) = perform {
        repository.restore(resource, revision)
    }

    fun delete(resource: ManagedResource) = perform { repository.delete(resource) }

    private fun perform(action: suspend () -> Unit) {
        viewModelScope.launch {
            _status.value = null
            runCatching { action() }.onFailure { _status.value = it.message }
        }
    }
}

class ResourceViewModelFactory(
    private val context: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(ResourceViewModel::class.java))
        return ResourceViewModel(ResourceRepository(context)) as T
    }
}
