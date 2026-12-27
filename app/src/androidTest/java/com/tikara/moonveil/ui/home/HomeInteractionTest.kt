package com.tikara.moonveil.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.Profile
import com.tikara.moonveil.core.runtime.CoreSession
import com.tikara.moonveil.core.runtime.RuntimeStatus
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.ui.profile.AddProfileSheet
import com.tikara.moonveil.ui.theme.MoonveilTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val alpha = ConfigDocument(name = "Alpha", targetCore = CoreType.Mihomo)
    private val beta = ConfigDocument(name = "Beta", targetCore = CoreType.SingBox)

    @Composable
    private fun Screen(
        documents: List<ConfigDocument> = emptyList(),
        selected: ConfigDocument? = documents.firstOrNull(),
        status: RuntimeStatus = RuntimeStatus(),
        tun: Boolean = false,
        onTunChange: (Boolean) -> Unit = {},
        onSelect: (String) -> Unit = {},
        onConnect: () -> Unit = {},
        onStop: () -> Unit = {},
        onSubscribe: () -> Unit = {},
        onImport: () -> Unit = {},
    ) {
        MoonveilTheme {
            HomeScreen(PaddingValues(), status, documents, selected, tun, onTunChange, onSelect, onConnect,
                onStop, onReload = {}, onConfigure = {}, onSubscribe = onSubscribe, onImport = onImport,
                onProxies = {}, onConnections = {})
        }
    }

    @Test
    fun emptyHomeOffersBothImportPaths() {
        var subscriptions = 0
        var files = 0
        compose.setContent { Screen(onSubscribe = { subscriptions++ }, onImport = { files++ }) }
        compose.onNodeWithText(app.getString(R.string.home_welcome_title)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.add_subscription)).performClick()
        compose.onNodeWithText(app.getString(R.string.import_file)).performClick()
        compose.onNodeWithText(app.getString(R.string.home_connect)).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, subscriptions); assertEquals(1, files) }
    }

    @Test
    fun homeModeAndConnectionAreSeparateActions() {
        var tun by mutableStateOf(false)
        var connections = 0
        compose.setContent {
            Screen(listOf(alpha), tun = tun, onTunChange = { tun = it }, onConnect = { connections++ })
        }
        compose.onNodeWithText(app.getString(R.string.home_mode_vpn)).performClick()
        compose.runOnIdle { assertTrue(tun); assertEquals(0, connections) }
        compose.onNodeWithText(app.getString(R.string.home_connect)).performClick()
        compose.runOnIdle { assertEquals(1, connections) }
    }

    @Test
    fun configurationSelectionSkipsUndownloadedSourcesAndDoesNotConnect() {
        val pending = ConfigDocument(name = "Pending", targetCore = CoreType.Mihomo,
            source = ConfigSource("https://example.org/profile", CoreType.Mihomo))
        var selected by mutableStateOf(alpha)
        compose.setContent {
            Screen(listOf(alpha, beta, pending), selected = selected,
                onSelect = { id -> selected = if (id == beta.id) beta else alpha })
        }
        compose.onNodeWithText(app.getString(R.string.home_choose_profile)).performClick()
        compose.onNodeWithText("Pending").assertIsNotEnabled()
        compose.onNodeWithText("Beta").performClick()
        compose.runOnIdle { assertEquals(beta.id, selected.id) }
        compose.onNodeWithText("Beta").assertIsDisplayed()
    }

    @Test
    fun runningSessionRemainsVisibleAfterFailedSwitch() {
        val session = CoreSession(StartRequest(alpha.id, true), "", CoreType.Mihomo, 1, alpha.name,
            PlatformNetworkPolicy(), "http://127.0.0.1:9090", "")
        var stopped = false
        compose.setContent {
            Screen(listOf(alpha), status = RuntimeStatus(CoreState.Failed("Switch failed"), session, error = "Switch failed"),
                onStop = { stopped = true })
        }
        compose.onNodeWithText(app.getString(R.string.home_connected)).assertIsDisplayed()
        compose.onNodeWithText("Switch failed").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.home_mode_proxy)).assertIsNotEnabled()
        compose.onNodeWithText(app.getString(R.string.home_disconnect)).performClick()
        compose.runOnIdle { assertTrue(stopped) }
    }

    @Test
    fun startingSessionDoesNotOfferAnotherConnection() {
        compose.setContent { Screen(listOf(alpha), status = RuntimeStatus(CoreState.Starting)) }
        compose.onNodeWithText(app.getString(R.string.home_connecting)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.home_connect)).assertDoesNotExist()
    }

    @Test
    fun subscriptionNameIsOptionalAndAdvancedOptionsStartCollapsed() {
        var saved: Profile? = null
        compose.setContent { MoonveilTheme { AddProfileSheet(null, onDismissRequest = {}) { saved = it } } }
        compose.onNodeWithText(app.getString(R.string.profile_update_interval)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.profile_source_label_url))
            .performTextReplacement("https://example.org/subscription")
        compose.onNodeWithText(app.getString(R.string.profile_add_download)).assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals("example.org", saved?.name)
            assertEquals(Profile.Source.Url("https://example.org/subscription"), saved?.source)
            assertFalse(saved?.throughProxy == true)
        }
    }

    @Test
    fun invalidUpdateIntervalDoesNotDisableAutomaticUpdatesSilently() {
        val profile = Profile(name = "Test", source = Profile.Source.Url("https://example.org/sub"), updateIntervalMinutes = 60)
        compose.setContent { MoonveilTheme { AddProfileSheet(profile, onDismissRequest = {}) {} } }
        compose.onNodeWithText(app.getString(R.string.show_advanced)).performScrollTo().performClick()
        val field = compose.onNodeWithText(app.getString(R.string.profile_update_interval))
        val save = compose.onNodeWithText(app.getString(R.string.profile_save))
        for (invalid in listOf("-15", "5m", "999999999999999999999")) {
            field.performScrollTo().performTextReplacement(invalid)
            save.assertIsNotEnabled()
        }
        field.performTextReplacement("30")
        save.assertIsEnabled()
    }

    @Test
    fun editingSourcePreservesCollapsedAdvancedOptions() {
        val profile = Profile(name = "Subscription", source = Profile.Source.Url("https://example.org/profile"),
            updateIntervalMinutes = 60, userAgent = "Client", throughProxy = true)
        var saved: Profile? = null
        compose.setContent { MoonveilTheme { AddProfileSheet(profile, onDismissRequest = {}) { saved = it } } }
        compose.onNodeWithText(app.getString(R.string.profile_update_interval)).assertDoesNotExist()
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithText(app.getString(R.string.profile_save)).performClick()
        compose.runOnIdle { assertEquals(profile, saved) }
    }
}
