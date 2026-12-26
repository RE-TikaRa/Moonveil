package com.tikara.moonveil.core.runtime

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.ProxyGroup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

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
    val outboundIds: Map<String, String> = emptyMap(),
    val selectors: Map<String, List<String>> = emptyMap(),
    val resourceIds: Set<String> = emptySet(),
) {
    val profileId get() = request.profileId
    val tunEnabled get() = request.tunEnabled

    internal fun selectionKey(tag: String) = outboundIds[tag] ?: tag

    internal fun selected(group: ProxyGroup, selections: Map<String, String>): String? {
        val id = selections[selectionKey(group.name)] ?: return null
        return group.proxies.find { selectionKey(it) == id }
    }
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

    private fun selectionKey(id: String) = stringPreferencesKey("runtime_selectors_$id")

    suspend fun selections(id: String): Map<String, String> {
        val raw = dataStore.data.first()[selectionKey(id)] ?: return emptyMap()
        val json = JSONObject(raw)
        return json.keys().asSequence().associateWith(json::getString)
    }

    suspend fun select(session: CoreSession, group: String, proxy: String) {
        val key = selectionKey(session.profileId)
        dataStore.edit {
            val selections = JSONObject(it[key] ?: "{}")
            it[key] = selections.put(session.selectionKey(group), session.selectionKey(proxy)).toString()
        }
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
            it.remove(selectionKey(id))
            if (it[profileIdKey] == id) {
                it.remove(profileIdKey)
                it.remove(tunEnabledKey)
                it.remove(resumeKey)
            }
        }
    }
}
