package com.tikara.moonveil.core.profile

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tikara.moonveil.core.access.AppAccessStore
import com.tikara.moonveil.core.access.AppSort
import com.tikara.moonveil.core.access.InstalledApp
import com.tikara.moonveil.core.access.importPackages
import com.tikara.moonveil.core.access.visibleApps
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigLibrary
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.runtime.CoreSession
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.ProxyLayout
import com.tikara.moonveil.core.runtime.ProxyOrder
import com.tikara.moonveil.core.runtime.StartRequest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileStoreTest {
    private val preferences = object : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(mutablePreferencesOf())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test
    fun providerIntervalRespectsManualAndExistingSchedules() {
        val source = ConfigSource("https://example.org/test")
        assertEquals(180L, source.withHeaders(null, "3", true).intervalMinutes)
        assertEquals(0L, source.copy(useServerInterval = false).withHeaders(null, "3", true).intervalMinutes)
        assertEquals(15L, source.copy(intervalMinutes = 15).withHeaders(null, "3", true).intervalMinutes)
        assertEquals(0L, source.withHeaders(null, "3", false).intervalMinutes)
        assertEquals(source, source.withHeaders("total=0; expire=-1", Long.MAX_VALUE.toString(), true))
    }

    @Test
    fun routingEditsUseCurrentSelectionAndRejectInvalidImports() = runBlocking {
        val apps = listOf(InstalledApp("Browser", "example.b", 2, 1, false),
            InstalledApp("Reader", "example.r", 1, 2, false), InstalledApp("System", "android", 0, 3, true))
        val store = AppAccessStore(preferences)
        store.set(AppAccessStore.sortKey, AppSort.Installed.name)
        assertEquals(listOf(apps[1], apps[0]), store.settings.first().visibleApps(apps, "EXAMPLE"))
        store.select { it + "android" }
        store.select { it + "example.r" }
        store.set(AppAccessStore.systemKey, true)
        store.set(AppAccessStore.reverseKey, true)
        val settings = store.settings.first()
        assertEquals(listOf(apps[1], apps[2], apps[0]), settings.visibleApps(apps, ""))
        assertEquals(setOf("android", "example.r"), "android\r\nexample.r\nandroid".importPackages(settings.packages))
        assertNull("android\nmissing".importPackages(settings.packages))
        assertNull("".importPackages(settings.packages))
        val backup = AppSettingsStore(preferences)
        assertTrue(runCatching { backup.restore(backup.snapshot().put("access_mode", "invalid")) }.isFailure)
        assertEquals(settings, store.settings.first())
    }

    @Test
    fun batchReportsTheFailedSourceAndContinuesWithoutLeakingItsAddress() = runBlocking {
        val documents = List(3) { ConfigDocument(name = "Profile $it", targetCore = CoreType.Mihomo,
            source = ConfigSource("https://example.org/$it")) }
        val local = ConfigDocument(name = "Local", targetCore = CoreType.Mihomo)
        val profiles = ConfigLibrary(documents.reversed() + local).profiles
        assertEquals(documents, profiles)
        val visited = mutableListOf<String>()
        val failures = updateProfiles(profiles) { index, profile ->
            visited += profile.id
            if (index == 1) error("HTTP 403 https://example.org/private")
        }
        assertEquals(profiles.map { it.id }, visited)
        assertEquals(mapOf(profiles[1].id to "HTTP 403 [URL]"), failures)
    }

    @Test
    fun migrationTracksEachSourceWithoutRemovingOriginalPreferences() = runBlocking {
        val ids = List(2) { UUID.randomUUID().toString() }
        val original = mutablePreferencesOf()
        original[stringPreferencesKey("profile_ids")] = ids.joinToString("|")
        for ((index, id) in ids.withIndex()) {
            original[stringPreferencesKey("profile_name_$id")] = "配置 $index"
            original[stringPreferencesKey("profile_source_type_$id")] = if (index == 0) "url" else "file"
            original[stringPreferencesKey("profile_source_value_$id")] =
                if (index == 0) "https://example.org/配置" else "content://example/local"
            original[stringPreferencesKey("profile_interval_$id")] = "15"
            original[stringPreferencesKey("profile_content_file_$id")] = "profiles/$id.yaml"
        }
        preferences.data.value = original
        val store = ProfileStore(preferences)
        val profiles = store.previousProfiles.first()
        assertEquals(ids, profiles.map { it.id })
        assertTrue(profiles.first().source?.remote == true)
        assertTrue(profiles.last().source?.remote == false)
        assertTrue(profiles.all { it.nativeSnapshotId == "profiles/${it.id}.yaml" && it.source?.intervalMinutes == 15L })
        store.migrated(ids.first())
        assertEquals(profiles.drop(1), ProfileStore(preferences).previousProfiles.first())
        store.migrated(ids.last())
        assertTrue(ProfileStore(preferences).previousProfiles.first().isEmpty())
        assertTrue(original.asMap().all { (key, value) -> preferences.data.value.asMap()[key] == value })
    }

    @Test
    fun choosingWhileStoppedChangesTheTileWithoutEnablingAutoStart() = runBlocking {
        val sessions = CoreSessionStore(preferences)
        sessions.save(StartRequest("first", true))
        sessions.stopped()
        sessions.choose("second")
        val reopened = CoreSessionStore(preferences)
        assertEquals(StartRequest("second", true), reopened.lastRequest.first())
        assertNull(reopened.resumeRequest.first())
        AppSettingsStore(preferences).setTunEnabled(false)
        assertEquals(StartRequest("second", false), reopened.lastRequest.first())
    }

    @Test
    fun proxyLayoutRemembersTheGroupPerProfile() = runBlocking {
        val store = CoreSessionStore(preferences)
        val layout = ProxyLayout(3, ProxyOrder.Latency, true, "Main")
        store.save(StartRequest("one", false))
        store.setLayout("one", layout)
        store.save(StartRequest("two", true))
        assertEquals(layout.copy(group = null), store.layout.first())
        store.save(StartRequest("one", true))
        assertEquals(layout, CoreSessionStore(preferences).layout.first())
        store.forget("one")
        store.save(StartRequest("one", false))
        assertNull(store.layout.first().group)
    }

    @Test
    fun stopAndRenamePreserveSelectionsUntilDeletion() = runBlocking {
        val store = CoreSessionStore(preferences)
        val active = CoreSession(StartRequest("profile", false), "", CoreType.Mihomo, 1, "Local",
            PlatformNetworkPolicy(), "", "", outboundIds = mapOf("Select" to "group", "A" to "node"))
        store.save(active.request)
        store.select(active, "Select", "A")
        store.stopped()
        val reopened = CoreSessionStore(preferences)
        assertNull(reopened.resumeRequest.first())
        assertEquals(active.request, reopened.lastRequest.first())
        val choices = reopened.selections("profile")
        assertEquals(mapOf("group" to "node"), choices)
        assertTrue(reopened.selections("other").isEmpty())
        val renamed = active.copy(outboundIds = mapOf("Group" to "group", "A1" to "node"))
        val group = ProxyGroup("Group", "Selector", null, listOf("A10", "A1"))
        assertEquals("A1", renamed.selected(group, choices))
        assertNull(renamed.selected(group.copy(proxies = listOf("A10")), choices))
        reopened.forget("profile")
        assertNull(reopened.lastRequest.first())
        assertTrue(reopened.selections("profile").isEmpty())
    }
}
