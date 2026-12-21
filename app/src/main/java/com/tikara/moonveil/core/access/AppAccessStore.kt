package com.tikara.moonveil.core.access

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tikara.moonveil.core.profile.moonveilDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AccessMode { All, AllowList, DenyList }

data class AppAccessSettings(
    val mode: AccessMode = AccessMode.All,
    val packages: Set<String> = emptySet(),
)

class AppAccessStore(private val dataStore: DataStore<Preferences>) {
    private val modeKey = stringPreferencesKey("access_mode")
    private val packagesKey = stringPreferencesKey("access_packages")

    val settings: Flow<AppAccessSettings> = dataStore.data.map { preferences ->
        AppAccessSettings(
            mode = runCatching { AccessMode.valueOf(preferences[modeKey] ?: AccessMode.All.name) }
                .getOrDefault(AccessMode.All),
            packages = preferences[packagesKey]
                ?.split('|')
                ?.filter(String::isNotBlank)
                ?.toSet()
                .orEmpty(),
        )
    }

    suspend fun setMode(mode: AccessMode) {
        dataStore.edit { it[modeKey] = mode.name }
    }

    suspend fun setPackages(packages: Set<String>) {
        dataStore.edit { it[packagesKey] = packages.joinToString("|") }
    }
}
