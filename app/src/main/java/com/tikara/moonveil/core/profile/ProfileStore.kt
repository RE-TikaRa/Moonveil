package com.tikara.moonveil.core.profile

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tikara.moonveil.core.model.Profile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private const val PROFILE_IDS = "profile_ids"
private const val PROFILE_NAME = "profile_name_"
private const val PROFILE_SOURCE_TYPE = "profile_source_type_"
private const val PROFILE_SOURCE_VALUE = "profile_source_value_"
private const val PROFILE_INTERVAL = "profile_interval_"
private const val PROFILE_CONTENT_FILE = "profile_content_file_"

val Context.moonveilDataStore: DataStore<Preferences> by preferencesDataStore(name = "moonveil")

class ProfileStore(
    private val dataStore: DataStore<Preferences>,
) {
    val profiles: Flow<List<Profile>> = dataStore.data.map { preferences ->
        val ids = preferences[stringPreferencesKey(PROFILE_IDS)]
            ?.split('|')
            ?.filter(String::isNotBlank)
            .orEmpty()

        ids.mapNotNull { id ->
            val name = preferences[stringPreferencesKey(PROFILE_NAME + id)] ?: return@mapNotNull null
            val sourceType = preferences[stringPreferencesKey(PROFILE_SOURCE_TYPE + id)] ?: return@mapNotNull null
            val sourceValue = preferences[stringPreferencesKey(PROFILE_SOURCE_VALUE + id)] ?: return@mapNotNull null
            val source = when (sourceType) {
                "file" -> Profile.Source.File(sourceValue)
                "url" -> Profile.Source.Url(sourceValue)
                else -> return@mapNotNull null
            }
            Profile(
                id = id,
                name = name,
                source = source,
                updateIntervalMinutes = preferences[stringPreferencesKey(PROFILE_INTERVAL + id)]
                    ?.toLongOrNull()
                    ?: 0,
                contentFile = preferences[stringPreferencesKey(PROFILE_CONTENT_FILE + id)],
            )
        }
    }

    suspend fun save(profile: Profile) {
        dataStore.edit { preferences ->
            val ids = preferences[stringPreferencesKey(PROFILE_IDS)]
                ?.split('|')
                ?.filter(String::isNotBlank)
                .orEmpty()
                .toMutableList()
            if (profile.id !in ids) {
                ids += profile.id
            }

            val source = when (val value = profile.source) {
                is Profile.Source.File -> "file" to value.path
                is Profile.Source.Url -> "url" to value.value
            }
            preferences[stringPreferencesKey(PROFILE_IDS)] = ids.joinToString("|")
            preferences[stringPreferencesKey(PROFILE_NAME + profile.id)] = profile.name
            preferences[stringPreferencesKey(PROFILE_SOURCE_TYPE + profile.id)] = source.first
            preferences[stringPreferencesKey(PROFILE_SOURCE_VALUE + profile.id)] = source.second
            preferences[stringPreferencesKey(PROFILE_INTERVAL + profile.id)] =
                profile.updateIntervalMinutes.toString()
            if (profile.contentFile == null) {
                preferences.remove(stringPreferencesKey(PROFILE_CONTENT_FILE + profile.id))
            } else {
                preferences[stringPreferencesKey(PROFILE_CONTENT_FILE + profile.id)] = profile.contentFile
            }
        }
    }

    suspend fun delete(id: String) {
        dataStore.edit { preferences ->
            val ids = preferences[stringPreferencesKey(PROFILE_IDS)]
                ?.split('|')
                ?.filter { it.isNotBlank() && it != id }
                .orEmpty()
            preferences[stringPreferencesKey(PROFILE_IDS)] = ids.joinToString("|")
            preferences.remove(stringPreferencesKey(PROFILE_NAME + id))
            preferences.remove(stringPreferencesKey(PROFILE_SOURCE_TYPE + id))
            preferences.remove(stringPreferencesKey(PROFILE_SOURCE_VALUE + id))
            preferences.remove(stringPreferencesKey(PROFILE_INTERVAL + id))
            preferences.remove(stringPreferencesKey(PROFILE_CONTENT_FILE + id))
        }
    }
}
