package com.tikara.moonveil.core.profile

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private const val PROFILE_IDS = "profile_ids"
private const val PROFILE_NAME = "profile_name_"
private const val PROFILE_SOURCE_TYPE = "profile_source_type_"
private const val PROFILE_SOURCE_VALUE = "profile_source_value_"
private const val PROFILE_CORE_TYPE = "profile_core_type_"
private const val PROFILE_INTERVAL = "profile_interval_"
private const val PROFILE_CONTENT_FILE = "profile_content_file_"
private const val PROFILE_LAST_UPDATED = "profile_last_updated_"

val Context.moonveilDataStore: DataStore<Preferences> by preferencesDataStore(name = "moonveil")

class ProfileStore(
    private val dataStore: DataStore<Preferences>,
) {
    private fun migratedKey(id: String) = booleanPreferencesKey("profile_migrated_$id")

    val previousProfiles: Flow<List<ConfigDocument>> = dataStore.data.map { preferences ->
        val ids = preferences[stringPreferencesKey(PROFILE_IDS)]
            ?.split('|')
            ?.filter(String::isNotBlank)
            .orEmpty()

        ids.mapNotNull { id ->
            if (preferences[migratedKey(id)] == true) return@mapNotNull null
            val name = preferences[stringPreferencesKey(PROFILE_NAME + id)] ?: return@mapNotNull null
            val sourceType = preferences[stringPreferencesKey(PROFILE_SOURCE_TYPE + id)] ?: return@mapNotNull null
            val sourceValue = preferences[stringPreferencesKey(PROFILE_SOURCE_VALUE + id)] ?: return@mapNotNull null
            val coreName = preferences[stringPreferencesKey(PROFILE_CORE_TYPE + id)] ?: CoreType.Mihomo.name
            val core = CoreType.entries.find { it.name == coreName }
            val interval = (preferences[stringPreferencesKey(PROFILE_INTERVAL + id)] ?: "0").toLongOrNull()
            if (core == null || interval == null || sourceType !in setOf("url", "file")) {
                RuntimeLog.append("error", "旧订阅的来源类型、核心或更新间隔无效 · $name")
                return@mapNotNull null
            }
            ConfigDocument(
                id = id, name = name,
                targetCore = core,
                source = ConfigSource(sourceValue,
                    intervalMinutes = interval,
                    lastUpdatedAt = preferences[stringPreferencesKey(PROFILE_LAST_UPDATED + id)]?.toLong()),
                nativeSnapshotId = preferences[stringPreferencesKey(PROFILE_CONTENT_FILE + id)],
            )
        }
    }

    suspend fun migrated(id: String) {
        dataStore.edit { it[migratedKey(id)] = true }
    }
}
