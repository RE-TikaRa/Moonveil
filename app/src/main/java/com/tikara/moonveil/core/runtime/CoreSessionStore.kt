package com.tikara.moonveil.core.runtime

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.GroupHealthCheck
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.settings.tunKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

data class StartRequest(val profileId: String, val tunEnabled: Boolean)

data class DnsSummary(val mode: String, val servers: List<String>, val policies: Int)

enum class ProxyOrder { Default, Name, Latency }

data class ProxyLayout(
    val columns: Int = 2,
    val order: ProxyOrder = ProxyOrder.Default,
    val selectorsOnly: Boolean = false,
    val group: String? = null,
)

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
    val defaultMode: String = "rule",
    val providerIdentity: (() -> ByteArray)? = null,
    val healthChecks: Map<String, GroupHealthCheck> = emptyMap(),
    val dns: DnsSummary? = null,
    val subtitlePattern: Regex? = null,
) {
    val profileId get() = request.profileId
    val tunEnabled get() = request.tunEnabled

    internal fun canReload(next: CoreSession) = coreType == CoreType.Mihomo && next.coreType == coreType &&
        tunEnabled == next.tunEnabled && (!tunEnabled || policy == next.policy)

    internal fun selectionKey(tag: String) = outboundIds[tag] ?: tag

    internal fun selected(group: ProxyGroup, selections: Map<String, String>): String? {
        val id = selections[selectionKey(group.name)] ?: return null
        return group.proxies.find { selectionKey(it) == id }
    }
}

class CoreSessionStore(private val dataStore: DataStore<Preferences>) {
    private val profileIdKey = stringPreferencesKey("runtime_profile_id")
    private val resumeKey = booleanPreferencesKey("runtime_resume")

    private val columnKey = intPreferencesKey("proxy_columns")
    private val orderKey = stringPreferencesKey("proxy_order")
    private val selectorsKey = booleanPreferencesKey("proxy_selectors_only")
    private fun groupKey(id: String) = stringPreferencesKey("proxy_group_$id")

    val layout = dataStore.data.map { prefs ->
        ProxyLayout(prefs[columnKey] ?: 2, prefs[orderKey]?.let(ProxyOrder::valueOf) ?: ProxyOrder.Default,
            prefs[selectorsKey] ?: false, prefs[profileIdKey]?.let { prefs[groupKey(it)] })
    }

    suspend fun setLayout(id: String, layout: ProxyLayout) {
        require(layout.columns in 1..3)
        dataStore.edit { prefs ->
            prefs[columnKey] = layout.columns
            prefs[orderKey] = layout.order.name
            prefs[selectorsKey] = layout.selectorsOnly
            layout.group?.let { prefs[groupKey(id)] = it }
        }
    }

    val lastRequest = dataStore.data.map { values ->
        values[profileIdKey]?.let { StartRequest(it, values[tunKey] ?: false) }
    }

    val resumeRequest = dataStore.data.map { values ->
        if (values[resumeKey] != true) return@map null
        values[profileIdKey]?.let { StartRequest(it, values[tunKey] ?: false) }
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

    suspend fun choose(id: String) {
        dataStore.edit {
            it[profileIdKey] = id
            it[resumeKey] = false
        }
    }

    suspend fun save(request: StartRequest) {
        dataStore.edit {
            it[profileIdKey] = request.profileId
            it[tunKey] = request.tunEnabled
            it[resumeKey] = true
        }
    }

    suspend fun stopped() {
        dataStore.edit { it[resumeKey] = false }
    }

    suspend fun forget(id: String) {
        dataStore.edit {
            it.remove(selectionKey(id))
            it.remove(groupKey(id))
            if (it[profileIdKey] == id) {
                it.remove(profileIdKey)
                it.remove(resumeKey)
            }
        }
    }
}
