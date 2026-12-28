package com.tikara.moonveil.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.diagnostics.StartupHealth
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.runtime.CoreSession
import com.tikara.moonveil.core.runtime.RuntimeStatus
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.ui.diagnostics.StartupNotice
import com.tikara.moonveil.ui.profile.AddProfileSheet
import com.tikara.moonveil.ui.profile.SubscriptionImport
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
    fun startupNoticeOpensDiagnosticsOnlyOnRequest() {
        var health by mutableStateOf(StartupHealth(emptyList(), null, null))
        var inspections = 0
        compose.setContent { MoonveilTheme { StartupNotice(health) {
            if (it) inspections++
            health = StartupHealth(emptyList(), null, null)
        } } }
        val inspect = compose.onNodeWithText(app.getString(R.string.diagnostics_title))
        inspect.assertDoesNotExist()
        compose.runOnIdle { health = StartupHealth(emptyList(), 1000L, android.app.ApplicationExitInfo.REASON_ANR) }
        compose.onNodeWithText(app.getString(R.string.previous_crash)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.exit_anr)).assertIsDisplayed()
        inspect.performClick()
        inspect.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, inspections) }
    }

    @Test
    fun missingCoreNoticeCanBeDismissed() {
        var health by mutableStateOf(StartupHealth(listOf("libmihomo.so"), null, null))
        compose.setContent { MoonveilTheme { StartupNotice(health) {
            check(!it)
            health = StartupHealth(emptyList(), null, null)
        } } }
        compose.onNodeWithText("libmihomo.so").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.install_builds)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.continue_to_app)).performClick()
        compose.onNodeWithText("libmihomo.so").assertDoesNotExist()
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
            source = ConfigSource("https://example.org/profile"))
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
    fun externalSourceReturnsAnEditableSubscription() {
        var received by mutableStateOf<ConfigDocument?>(null)
        compose.setContent { MoonveilTheme { SubscriptionImport { received = it } } }
        compose.onNodeWithContentDescription(app.getString(R.string.provider_details, "Example Source")).assertIsDisplayed()
        compose.onNodeWithText("Example Source").performClick()
        compose.waitUntil(10000) { received != null }
        assertEquals("External", received?.name)
        assertEquals("https://example.org/subscription", received?.source?.location)
    }

    @Test
    fun subscriptionNameIsOptionalAndAdvancedOptionsStartCollapsed() {
        var saved: ConfigDocument? = null
        compose.setContent { MoonveilTheme { AddProfileSheet(null, onDismissRequest = {}) { saved = it } } }
        compose.onNodeWithText(app.getString(R.string.profile_update_interval)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.profile_source_label_url))
            .performTextReplacement("https://example.org/subscription")
        compose.onNodeWithText(app.getString(R.string.profile_add_download))
            .assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle {
            assertEquals("example.org", saved?.name)
            assertEquals(ConfigSource("https://example.org/subscription"), saved?.source)
            assertFalse(saved?.source?.throughProxy == true)
        }
    }

    @Test
    fun invalidUpdateIntervalDoesNotDisableAutomaticUpdatesSilently() {
        val profile = ConfigDocument(name = "Test", targetCore = CoreType.Mihomo, source = ConfigSource("https://example.org/sub", 60))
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
    fun failedSubscriptionSaveKeepsTheFormOpenForCorrections() {
        val profile = ConfigDocument(name = "Subscription", targetCore = CoreType.Mihomo, source = ConfigSource("https://example.org"))
        var attempts = 0
        compose.setContent { MoonveilTheme { AddProfileSheet(profile, onDismissRequest = {}) {
            if (++attempts == 1) error("Invalid source")
        } } }
        val save = compose.onNodeWithText(app.getString(R.string.profile_save))
        save.performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Invalid source").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.profile_source_label_url)).performTextReplacement("https://example.org/new")
        save.performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(2, attempts) }
    }

    @Test
    fun editingSourcePreservesCollapsedAdvancedOptions() {
        val profile = ConfigDocument(name = "Subscription", targetCore = CoreType.Mihomo,
            source = ConfigSource("https://example.org/profile", 60, userAgent = "Client", throughProxy = true))
        var saved: ConfigDocument? = null
        compose.setContent { MoonveilTheme { AddProfileSheet(profile, onDismissRequest = {}) { saved = it } } }
        compose.onNodeWithText(app.getString(R.string.profile_update_interval)).assertDoesNotExist()
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithText(app.getString(R.string.profile_save)).performClick()
        compose.runOnIdle { assertEquals(profile, saved) }
    }
}
