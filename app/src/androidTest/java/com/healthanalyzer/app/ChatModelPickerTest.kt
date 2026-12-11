package com.healthanalyzer.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.ai.AiProviderEntity
import com.healthanalyzer.app.ai.ModelListSource
import com.healthanalyzer.app.ai.Protocol
import com.healthanalyzer.app.ui.ChatModelPicker
import com.healthanalyzer.app.ui.ProviderModels
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The chat's provider + model picker, with fake providers and model lists (no network). */
@RunWith(AndroidJUnit4::class)
class ChatModelPickerTest {
    @get:Rule
    val rule = createComposeRule()

    private val providers = listOf(
        AiProviderEntity(1, "Claude", Protocol.ANTHROPIC, "https://api.anthropic.com", "", "claude-opus-5-5"),
        AiProviderEntity(2, "Gemini", Protocol.GEMINI, "https://generativelanguage.googleapis.com", "", "gemini-2.5-flash"),
    )
    private val claudeLive = ProviderModels(models = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"))
    private val geminiLive = ProviderModels(models = listOf("gemini-2.5-flash", "gemini-2.5-pro"))

    private var listed by mutableStateOf<Map<Long, ProviderModels>>(emptyMap())
    private val fetched = mutableListOf<Long>()
    private val refreshed = mutableListOf<Long>()
    private var picked: Pair<Long, String>? = null
    private var dismissed = false

    private fun show(currentProviderId: Long? = 1, currentModel: String = "", models: Map<Long, ProviderModels> = emptyMap()) {
        listed = models
        rule.setContent {
            HealthAnalyzerTheme {
                ChatModelPicker(
                    providers = providers,
                    currentProviderId = currentProviderId,
                    currentModel = currentModel,
                    providerModels = listed,
                    onFetchModels = { fetched += it },
                    onRefreshModels = { refreshed += it },
                    onPick = { id, model -> picked = id to model },
                    onDismiss = { dismissed = true },
                )
            }
        }
    }

    @Test
    fun opening_asksForTheCurrentProvidersModels() {
        show(currentProviderId = 2)
        rule.onNodeWithTag("chat_model_picker").assertIsDisplayed()
        rule.onNodeWithText("Gemini").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(listOf(2L), fetched)
    }

    @Test
    fun loadingState_thenLiveList() {
        show(models = mapOf(1L to ProviderModels(loading = true)))
        rule.onNodeWithTag("chat_models_loading").assertIsDisplayed()
        rule.onNodeWithText("Loading models from Claude…").assertIsDisplayed()
        rule.onNodeWithTag("chat_models_refresh").assertIsNotEnabled()

        listed = mapOf(1L to claudeLive)
        rule.onNodeWithTag("chat_models_source").assertTextContains("3 models from Claude")
        rule.onNodeWithTag("chat_model_row_claude-sonnet-5-5").assertIsDisplayed()
        assertFalse(rule.onAllNodesWithTagExists("chat_models_loading"))
    }

    @Test
    fun pickingAModel_reportsProviderAndModel() {
        show(models = mapOf(1L to claudeLive))
        rule.onNodeWithTag("chat_model_row_claude-sonnet-5-5").performClick()
        assertEquals(1L to "claude-sonnet-5-5", picked)
    }

    @Test
    fun providersOwnModel_isMarked_andPicksBlank() {
        show(models = mapOf(1L to claudeLive))
        rule.onNodeWithTag("chat_model_default").assertTextContains("claude-opus-5-5", substring = true).assertIsSelected()
        rule.onNodeWithTag("chat_model_row_claude-opus-5-5").assertIsNotSelected()
        rule.onNodeWithTag("chat_model_default").performClick()
        assertEquals(1L to "", picked)
    }

    @Test
    fun currentModel_isMarked_evenWhenNotListed() {
        show(currentModel = "claude-custom-build", models = mapOf(1L to claudeLive))
        rule.onNodeWithTag("chat_model_row_claude-custom-build").assertIsDisplayed()
        rule.onNodeWithText("claude-custom-build").assertIsDisplayed()
        rule.onNodeWithTag("chat_model_default").assertIsNotSelected()
        rule.onNodeWithTag("chat_model_row_claude-custom-build").assertIsSelected()
    }

    @Test
    fun fetchError_showsMessage_andTheSavedList() {
        val savedList = ProviderModels(
            models = listOf("claude-opus-5-5", "claude-sonnet-5-5"),
            error = "Couldn't list models: Anthropic 401: invalid x-api-key",
            source = ModelListSource.CACHED,
            fetchedAtMs = 1_700_000_000_000,
        )
        show(models = mapOf(1L to savedList))
        rule.onNodeWithTag("chat_models_error").assertTextContains("Couldn't list models", substring = true)
        rule.onNodeWithTag("chat_models_source").assertTextContains("Saved list: 2 models", substring = true)
        rule.onNodeWithTag("chat_model_row_claude-sonnet-5-5").performClick()
        assertEquals(1L to "claude-sonnet-5-5", picked)
    }

    @Test
    fun noKey_showsBuiltInList() {
        show(
            models = mapOf(
                1L to ProviderModels(
                    models = listOf("claude-opus-5-5"),
                    error = "No API key saved for Claude, so its models can't be listed.",
                    source = ModelListSource.BUILT_IN,
                ),
            ),
        )
        rule.onNodeWithTag("chat_models_error").assertTextContains("No API key", substring = true)
        rule.onNodeWithTag("chat_models_source").assertTextContains("Built-in list: 1 model")
    }

    @Test
    fun switchingProvider_fetchesItsModels_andPicksFromThem() {
        show(models = mapOf(1L to claudeLive, 2L to geminiLive))
        rule.onNodeWithTag("chat_picker_provider").performClick()
        rule.onNodeWithText("Gemini").performClick()
        rule.waitForIdle()
        assertEquals(listOf(1L, 2L), fetched)
        rule.onNodeWithTag("chat_models_source").assertTextContains("2 models from Gemini")
        rule.onNodeWithTag("chat_model_row_gemini-2.5-pro").performClick()
        assertEquals(2L to "gemini-2.5-pro", picked)
    }

    @Test
    fun filter_narrowsTheList_andOffersACustomId() {
        show(models = mapOf(1L to claudeLive))
        rule.onNodeWithTag("chat_model_filter").performTextInput("sonnet")
        rule.onNodeWithTag("chat_model_row_claude-sonnet-5-5").assertIsDisplayed()
        assertFalse(rule.onAllNodesWithTagExists("chat_model_row_claude-opus-5-5"))
        rule.onNodeWithTag("chat_model_custom").assertTextContains("Use \"sonnet\"", substring = true)
        rule.onNodeWithTag("chat_model_custom").performClick()
        assertEquals(1L to "sonnet", picked)
    }

    @Test
    fun longList_scrollsToAModel() {
        val many = ProviderModels(models = (1..120).map { "vendor/model-$it" })
        show(models = mapOf(1L to many))
        rule.onNodeWithTag("chat_model_list").performScrollToNode(hasTestTag("chat_model_row_vendor/model-120"))
        rule.onNodeWithTag("chat_model_row_vendor/model-120").performClick()
        assertEquals(1L to "vendor/model-120", picked)
    }

    @Test
    fun duplicateOrReservedModelIds_doNotCrashTheList() {
        show(models = mapOf(1L to ProviderModels(models = listOf("default", "custom", "empty", "default"))))
        rule.onNodeWithTag("chat_model_row_custom").performClick()
        assertEquals(1L to "custom", picked)
    }

    @Test
    fun refresh_asksAgain_andCloseDismisses() {
        show(models = mapOf(1L to claudeLive))
        rule.onNodeWithTag("chat_models_refresh").performClick()
        assertEquals(listOf(1L), refreshed)
        rule.onNodeWithText("Close").performClick()
        assertTrue(dismissed)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagExists(tag: String): Boolean =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
}
