package com.tikara.moonveil.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.tikara.moonveil.core.profile.moonveilDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class AppSettings(
    val tunEnabled: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val autoStartEnabled: Boolean = false,
    val controllerAddress: String = "http://127.0.0.1:9090",
    val controllerSecret: String = "",
)

class AppSettingsStore(
    private val dataStore: DataStore<Preferences>,
) {
    private val tunKey = booleanPreferencesKey("settings_tun_enabled")
    private val notificationsKey = booleanPreferencesKey("settings_notifications_enabled")
    private val autoStartKey = booleanPreferencesKey("settings_auto_start_enabled")
    private val controllerAddressKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_controller_address")
    private val controllerSecretKey = androidx.datastore.preferences.core.stringPreferencesKey("settings_controller_secret")

    val settings: Flow<AppSettings> = dataStore.data.map { preferences ->
        AppSettings(
            tunEnabled = preferences[tunKey] ?: false,
            notificationsEnabled = preferences[notificationsKey] ?: true,
            autoStartEnabled = preferences[autoStartKey] ?: false,
            controllerAddress = preferences[controllerAddressKey] ?: "http://127.0.0.1:9090",
            controllerSecret = preferences[controllerSecretKey] ?: "",
        )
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
}
