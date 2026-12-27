package com.tikara.moonveil.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsStoreTest {
    private val preferences = object : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(mutablePreferencesOf())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test
    fun overridingOneFieldPreservesOtherValuesAndProtectsSecrets() = runBlocking {
        val store = AppSettingsStore(preferences)
        store.setMihomo(mapOf("mode" to "rule", "secret" to "private", "authentication" to "user:private"))
        store.setMihomo(mapOf("dns.fallback" to "", "tcp-concurrent" to "false"))
        val saved = store.snapshot()
        assertFalse("private" in saved.toString())
        store.setMihomo(mapOf("mode" to null))
        assertFalse(store.settings.first().mihomo.containsKey("mode"))
        store.restore(saved)
        val options = store.settings.first().mihomo
        assertTrue(options["mode"] == "rule" && options["dns.fallback"] == "" && options["tcp-concurrent"] == "false")
        assertFalse(options.containsKey("hosts"))
        assertTrue(runCatching { store.setMihomo(mapOf("port" to "99999")) }.isFailure)
        assertFalse("port" in store.settings.first().mihomo)
    }

    @Test
    fun networkOptionsPersistAcrossSettingsRestore() = runBlocking {
        val store = AppSettingsStore(preferences)
        store.setVpn(false, true, true, "mips")
        val saved = store.snapshot()
        store.setVpn(true, false, false, "gvisor")
        store.restore(saved)
        val restored = store.settings.first()
        assertFalse(restored.dnsHijacking)
        assertTrue(restored.allowBypass && restored.systemProxy)
        org.junit.Assert.assertEquals("mips", restored.tunStack)
    }

    @Test
    fun applicationOptionsPersistAndSurviveBackupRestore() = runBlocking {
        val store = AppSettingsStore(preferences)
        assertTrue(store.settings.first().autoRestart)
        assertFalse(store.settings.first().hideAppIcon)
        store.setApplication(false, true, true, true)
        val saved = store.snapshot()
        store.setApplication(true, false, false, false)
        store.restore(saved)
        val restored = AppSettingsStore(preferences).settings.first()
        assertFalse(restored.autoRestart)
        assertTrue(restored.hideAppIcon)
        assertTrue(restored.hideFromRecents)
        assertTrue(restored.dynamicNotification)
    }
}
