package com.tikara.moonveil.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.R
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import com.tikara.moonveil.ui.theme.MoonveilTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class OverrideInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = AppSettingsStore(object : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(mutablePreferencesOf())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    })

    @Test
    fun dnsPageKeepsSharedDefaultsSeparateFromMihomoOverrides() {
        val model = AppSettingsViewModel(store)
        compose.setContent { MoonveilTheme { DnsSettingsScreen(PaddingValues(), model) {} } }
        compose.onNodeWithText(app.getString(R.string.settings_dns_enabled)).assertExists()
        compose.onNodeWithText(app.getString(R.string.override_nameserver_policy)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.clear_override)).assertDoesNotExist()
    }

    @Test
    fun policyEditorRejectsBrokenLinesAndSavesOnlyTheSelectedField() {
        val model = AppSettingsViewModel(store)
        compose.setContent { MoonveilTheme { SettingsScreen(PaddingValues(), model) } }
        compose.onNodeWithText(app.getString(R.string.settings_search)).performTextReplacement("nameserver-policy")
        compose.onNodeWithText(app.getString(R.string.settings_dns_title)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.mihomo_override_settings)).performClick()
        compose.onNodeWithText(app.getString(R.string.override_nameserver_policy)).performClick()
        val input = compose.onNode(hasSetTextAction())
        val save = compose.onNodeWithText(app.getString(R.string.profile_save))
        input.performTextReplacement("broken")
        save.assertIsNotEnabled()
        val policy = "+.example.org=127.0.0.1"
        input.performTextReplacement(policy)
        save.assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(mapOf("dns.nameserver-policy" to policy), runBlocking { store.settings.first().mihomo })
    }
}
