package com.tikara.moonveil.core.runtime

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreType
import kotlinx.coroutines.flow.map

data class StartRequest(val profileId: String, val tunEnabled: Boolean)

data class CoreSession(
    val request: StartRequest,
    val configurationPath: String,
    val coreType: CoreType,
    val revision: Long,
    val name: String,
    val policy: PlatformNetworkPolicy,
    val controllerAddress: String,
    val controllerSecret: String,
    val labels: Map<String, String> = emptyMap(),
    val localProxies: List<LocalProxy> = emptyList(),
) {
    val profileId get() = request.profileId
    val tunEnabled get() = request.tunEnabled
}

class CoreSessionStore(private val dataStore: DataStore<Preferences>) {
    private val profileIdKey = stringPreferencesKey("runtime_profile_id")
    private val tunEnabledKey = booleanPreferencesKey("runtime_tun_enabled")
    private val resumeKey = booleanPreferencesKey("runtime_resume")

    val lastRequest = dataStore.data.map { values ->
        values[profileIdKey]?.let { StartRequest(it, values[tunEnabledKey] ?: false) }
    }

    val resumeRequest = dataStore.data.map { values ->
        if (values[resumeKey] != true) return@map null
        values[profileIdKey]?.let { StartRequest(it, values[tunEnabledKey] ?: false) }
    }

    suspend fun save(request: StartRequest) {
        dataStore.edit {
            it[profileIdKey] = request.profileId
            it[tunEnabledKey] = request.tunEnabled
            it[resumeKey] = true
        }
    }

    suspend fun stopped() {
        dataStore.edit { it[resumeKey] = false }
    }

    suspend fun forget(id: String) {
        dataStore.edit {
            if (it[profileIdKey] == id) {
                it.remove(profileIdKey)
                it.remove(tunEnabledKey)
                it.remove(resumeKey)
            }
        }
    }
}
