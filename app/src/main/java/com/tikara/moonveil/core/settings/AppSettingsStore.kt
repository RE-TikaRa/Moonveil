package com.tikara.moonveil.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tikara.moonveil.core.access.AccessMode
import com.tikara.moonveil.core.access.AppAccessStore
import com.tikara.moonveil.core.access.AppSort
import com.tikara.moonveil.core.config.mihomoFields
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import org.json.JSONObject

data class AppSettings(
    val tunEnabled: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val autoStartEnabled: Boolean = false,
    val autoBackupEnabled: Boolean = false,
    val controllerAddress: String = "http://127.0.0.1:9090",
    val controllerSecret: String = "",
    val dnsEnabled: Boolean = false,
    val dnsMode: String = "fake-ip",
    val dnsNameserver: String = "223.5.5.5",
    val ipv4Enabled: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val bypassLan: Boolean = false,
    val dnsHijacking: Boolean = true,
    val allowBypass: Boolean = false,
    val systemProxy: Boolean = false,
    val tunStack: String = "gvisor",
    val globalMerge: String = "",
    val globalScript: String = "",
    val theme: String = "system",
    val dynamicColor: Boolean = true,
    val autoRestart: Boolean = true,
    val hideAppIcon: Boolean = false,
    val hideFromRecents: Boolean = false,
    val dynamicNotification: Boolean = false,
    val mihomo: Map<String, String> = emptyMap(),
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavPassword: String = "",
) {
    fun localController(): String {
        val endpoint = java.net.URI(if ("://" in controllerAddress) controllerAddress else "http://$controllerAddress")
        require(endpoint.scheme == "http" && endpoint.host in setOf("127.0.0.1", "localhost", "[::1]") &&
            endpoint.port in 1..65535 && endpoint.rawUserInfo == null && endpoint.rawQuery == null &&
            endpoint.fragment == null && endpoint.path.orEmpty() in setOf("", "/")
        ) { "控制器需要本机地址和端口，例如 127.0.0.1:9090" }
        return "${endpoint.host}:${endpoint.port}"
    }
}

internal val tunKey = booleanPreferencesKey("settings_tun_enabled")

class AppSettingsStore(
    private val dataStore: DataStore<Preferences>,
) {
    private val notificationsKey = booleanPreferencesKey("settings_notifications_enabled")
    private val autoStartKey = booleanPreferencesKey("settings_auto_start_enabled")
    private val autoBackupKey = booleanPreferencesKey("settings_auto_backup_enabled")
    private val controllerAddressKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_controller_address")
    private val controllerSecretKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_controller_secret")
    private val dnsEnabledKey = booleanPreferencesKey("settings_dns_enabled")
    private val dnsModeKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_dns_mode")
    private val dnsNameserverKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_dns_nameserver")
    private val ipv6Key = booleanPreferencesKey("settings_ipv6_enabled")
    private val ipv4Key = booleanPreferencesKey("settings_ipv4_enabled")
    private val bypassLanKey = booleanPreferencesKey("settings_bypass_lan")
    private val hijackKey = booleanPreferencesKey("settings_dns_hijacking")
    private val bypassKey = booleanPreferencesKey("settings_allow_bypass")
    private val systemProxyKey = booleanPreferencesKey("settings_system_proxy")
    private val stackKey = stringPreferencesKey("settings_tun_stack")
    private val globalMergeKey = stringPreferencesKey("settings_global_merge")
    private val globalScriptKey = stringPreferencesKey("settings_global_script")
    private val themeKey = stringPreferencesKey("settings_theme")
    private val colorKey = booleanPreferencesKey("settings_dynamic_color")
    private val restartKey = booleanPreferencesKey("settings_auto_restart")
    private val hideIconKey = booleanPreferencesKey("settings_hide_app_icon")
    private val hideRecentsKey = booleanPreferencesKey("settings_hide_from_recents")
    private val trafficKey = booleanPreferencesKey("settings_dynamic_notification")
    private val overrides = mihomoFields.keys.associateWith { stringPreferencesKey("mihomo.$it") }
    private val webDavUrlKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_webdav_url")
    private val webDavUsernameKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_webdav_username")
    private val webDavPasswordKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_webdav_password")

    val settings: Flow<AppSettings> = dataStore.data.map { preferences ->
        AppSettings(
            tunEnabled = preferences[tunKey] ?: false,
            notificationsEnabled = preferences[notificationsKey] ?: true,
            autoStartEnabled = preferences[autoStartKey] ?: false,
            autoBackupEnabled = preferences[autoBackupKey] ?: false,
            controllerAddress = preferences[controllerAddressKey] ?: "http://127.0.0.1:9090",
            controllerSecret = preferences[controllerSecretKey] ?: "",
            dnsEnabled = preferences[dnsEnabledKey] ?: false,
            dnsMode = preferences[dnsModeKey] ?: "fake-ip",
            dnsNameserver = preferences[dnsNameserverKey] ?: "223.5.5.5",
            ipv6Enabled = preferences[ipv6Key] ?: true,
            ipv4Enabled = preferences[ipv4Key] ?: true,
            bypassLan = preferences[bypassLanKey] ?: false,
            dnsHijacking = preferences[hijackKey] ?: true,
            allowBypass = preferences[bypassKey] ?: false,
            systemProxy = preferences[systemProxyKey] ?: false,
            tunStack = preferences[stackKey] ?: "gvisor",
            globalMerge = preferences[globalMergeKey].orEmpty(),
            globalScript = preferences[globalScriptKey].orEmpty(),
            theme = preferences[themeKey] ?: "system",
            dynamicColor = preferences[colorKey] ?: true,
            autoRestart = preferences[restartKey] ?: true,
            hideAppIcon = preferences[hideIconKey] ?: false,
            hideFromRecents = preferences[hideRecentsKey] ?: false,
            dynamicNotification = preferences[trafficKey] ?: false,
            mihomo = buildMap {
                overrides.forEach { (path, key) -> preferences[key]?.let { put(path, it) } }
            },
            webDavUrl = preferences[webDavUrlKey] ?: "",
            webDavUsername = preferences[webDavUsernameKey] ?: "",
            webDavPassword = preferences[webDavPasswordKey] ?: "",
        )
    }

    private val flags = listOf(tunKey, notificationsKey, autoStartKey, autoBackupKey, dnsEnabledKey,
        ipv4Key, ipv6Key, bypassLanKey, colorKey, restartKey, hideIconKey, hideRecentsKey, trafficKey,
        hijackKey, bypassKey, systemProxyKey, AppAccessStore.reverseKey, AppAccessStore.systemKey)
    private val strings = listOf(controllerAddressKey, dnsModeKey, dnsNameserverKey, globalMergeKey, globalScriptKey,
        themeKey, stackKey, AppAccessStore.modeKey, AppAccessStore.packagesKey, AppAccessStore.sortKey) +
        overrides.filterKeys { !mihomoFields.getValue(it).sensitive && !it.startsWith("external-controller") }.values

    suspend fun snapshot(): JSONObject {
        val values = dataStore.data.first()
        return JSONObject().apply {
            flags.forEach { put(it.name, values[it]) }
            strings.forEach { put(it.name, values[it]) }
        }
    }

    fun validateSnapshot(json: JSONObject) {
        flags.forEach { if (json.has(it.name)) require(json.get(it.name) is Boolean) }
        strings.forEach { if (json.has(it.name)) require(json.get(it.name) is String) }
        if (json.has(AppAccessStore.modeKey.name)) AccessMode.valueOf(json.getString(AppAccessStore.modeKey.name))
        if (json.has(AppAccessStore.sortKey.name)) AppSort.valueOf(json.getString(AppAccessStore.sortKey.name))
        AppSettings(controllerAddress = json.optString(controllerAddressKey.name, AppSettings().controllerAddress)).localController()
        require(json.optBoolean(ipv4Key.name, true) || json.optBoolean(ipv6Key.name, true))
        require(json.optString(stackKey.name, "gvisor") in setOf("system", "gvisor", "mixed", "mips"))
        json.optString(globalMergeKey.name).takeIf(String::isNotBlank)?.let { JSONObject(it) }
        overrides.forEach { (path, key) ->
            if (json.has(key.name)) mihomoFields.getValue(path).parse(json.getString(key.name))
        }
    }

    suspend fun restore(json: JSONObject) {
        validateSnapshot(json)
        dataStore.edit { prefs ->
            flags.forEach { if (json.has(it.name)) prefs[it] = json.getBoolean(it.name) else prefs.remove(it) }
            strings.forEach { if (json.has(it.name)) prefs[it] = json.getString(it.name) else prefs.remove(it) }
        }
    }

    suspend fun setAutoBackup(enabled: Boolean) {
        dataStore.edit { it[autoBackupKey] = enabled }
    }

    suspend fun setTunEnabled(enabled: Boolean) {
        dataStore.edit { it[tunKey] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[notificationsKey] = enabled }
    }

    suspend fun setAutoStartEnabled(enabled: Boolean) {
        dataStore.edit { it[autoStartKey] = enabled }
    }

    suspend fun setController(address: String, secret: String) {
        dataStore.edit {
            it[controllerAddressKey] = address
            it[controllerSecretKey] = secret
        }
    }

    suspend fun setDns(enabled: Boolean, mode: String, nameserver: String) {
        val servers = nameserver.split(',', '\n').map(String::trim).filter(String::isNotEmpty)
        require(servers.isNotEmpty()) { "请填写 DNS 服务器" }
        require(servers.distinct().size == servers.size) { "DNS 服务器重复" }
        require(mode in setOf("fake-ip", "redir-host")) { "未知 DNS 增强模式" }
        dataStore.edit {
            it[dnsEnabledKey] = enabled
            it[dnsModeKey] = mode
            it[dnsNameserverKey] = servers.joinToString("\n")
        }
        RuntimeMonitor.updates.emit(RuntimeUpdate.Overrides)
    }

    suspend fun setNetwork(ipv4: Boolean, ipv6: Boolean, bypassLan: Boolean) {
        require(ipv4 || ipv6)
        dataStore.edit {
            it[ipv4Key] = ipv4
            it[ipv6Key] = ipv6
            it[bypassLanKey] = bypassLan
        }
    }

    suspend fun setVpn(dnsHijacking: Boolean, allowBypass: Boolean, systemProxy: Boolean, tunStack: String) {
        require(tunStack in setOf("system", "gvisor", "mixed", "mips"))
        dataStore.edit {
            it[hijackKey] = dnsHijacking
            it[bypassKey] = allowBypass
            it[systemProxyKey] = systemProxy
            it[stackKey] = tunStack
        }
    }

    suspend fun setTransforms(merge: String, script: String) {
        if (merge.isNotBlank()) org.json.JSONObject(merge)
        dataStore.edit {
            it[globalMergeKey] = merge
            it[globalScriptKey] = script
        }
    }

    suspend fun setMihomo(changes: Map<String, String?>) {
        var changed = false
        dataStore.edit { preferences ->
            changes.forEach { (path, value) ->
                val key = overrides.getValue(path)
                if (preferences[key] == value) return@forEach
                changed = true
                if (value == null) preferences.remove(key) else {
                    mihomoFields.getValue(path).parse(value)
                    preferences[key] = value
                }
            }
        }
        if (changed) RuntimeMonitor.updates.emit(RuntimeUpdate.Overrides)
    }

    suspend fun setTheme(theme: String, dynamicColor: Boolean) {
        dataStore.edit {
            it[themeKey] = theme
            it[colorKey] = dynamicColor
        }
    }

    suspend fun setApplication(autoRestart: Boolean, hideAppIcon: Boolean, hideFromRecents: Boolean, dynamicNotification: Boolean) {
        dataStore.edit {
            it[restartKey] = autoRestart
            it[hideIconKey] = hideAppIcon
            it[hideRecentsKey] = hideFromRecents
            it[trafficKey] = dynamicNotification
        }
    }

    suspend fun setWebDav(url: String, username: String, password: String) {
        dataStore.edit {
            it[webDavUrlKey] = url
            it[webDavUsernameKey] = username
            it[webDavPasswordKey] = password
        }
    }
}
