package com.tikara.moonveil.ui.config

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.ui.theme.MoonveilTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun invalidTextStaysEditableAndDoesNotExposeSensitiveErrorDetails() {
        var closed = false
        var saved: String? = null
        val dark = mutableStateOf(false)
        compose.setContent {
            MoonveilTheme(darkTheme = dark.value) {
                val scope = rememberCoroutineScope()
                val draft = remember {
                    ConfigDraft("Source", scope, read = { "{}" }) {
                        require(it == "valid") { "Invalid field · password=example" }
                        saved = it
                    }.also { it.load() }
                }
                key(dark.value) { ConfigTextEditor(draft) { closed = true } }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val save = compose.onNodeWithText(app.getString(R.string.profile_editor_save))
        field.performTextReplacement("")
        save.assertIsNotEnabled()
        field.performTextReplacement("invalid")
        save.performClick()
        compose.runOnIdle { dark.value = true }
        compose.onNodeWithText("Invalid field · password=[…]").assertIsDisplayed()
        compose.onNodeWithText("invalid").assertExists()
        compose.runOnIdle { assertFalse(closed) }
        field.performTextReplacement("valid")
        compose.onNodeWithText("Invalid field · password=[…]").assertDoesNotExist()
        save.performClick()
        compose.runOnIdle {
            assertEquals("valid", saved)
            assertTrue(closed)
        }
    }

    @Test
    fun profileFilesShowOnlyTheCurrentFolder() {
        val document = ConfigDocument(name = "Local", targetCore = CoreType.Mihomo,
            files = mapOf("rules/local.yaml" to "1", "rules/nested/other.yaml" to "2", "ruleset.yaml" to "3"))
        val model = ConfigStudioViewModel(app)
        compose.setContent {
            MoonveilTheme { ProfileFiles(document, model, remember { SnackbarHostState() }) }
        }
        val parent = compose.onNodeWithContentDescription(app.getString(R.string.file_parent))
        compose.onNodeWithText("local.yaml").assertDoesNotExist()
        compose.onNodeWithText("rules/").performClick()
        compose.onNodeWithText("ruleset.yaml").assertDoesNotExist()
        compose.onNodeWithText("local.yaml").assertIsDisplayed()
        compose.onNodeWithText("nested/").performClick()
        compose.onNodeWithText("other.yaml").assertIsDisplayed()
        parent.performClick()
        compose.onNodeWithText("local.yaml").assertIsDisplayed()
        parent.performClick()
        compose.onNodeWithText("ruleset.yaml").assertIsDisplayed()
    }

    @Test
    fun connectionSuggestionAndChosenActionReachTheSameRule() {
        val document = ConfigDocument(name = "Local", targetCore = CoreType.Mihomo)
        val suggested = RouteCondition.Domain("example.org")
        var saved: RouteRule? = null
        compose.setContent {
            MoonveilTheme(darkTheme = true, dynamicColor = false) {
                RuleEditor(document, suggestions = listOf(suggested), onDismiss = {}) { saved = it }
            }
        }
        compose.onNodeWithText("example.org").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.block)).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.profile_save)).performClick()
        compose.runOnIdle {
            assertEquals(suggested, saved?.condition)
            assertEquals(RouteAction.Block, saved?.action)
            assertTrue(saved?.name.orEmpty().contains("example.org"))
        }
    }
}
