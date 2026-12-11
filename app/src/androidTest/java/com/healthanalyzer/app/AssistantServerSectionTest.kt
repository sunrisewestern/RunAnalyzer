package com.healthanalyzer.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.assistant.AssistantServerSettings
import com.healthanalyzer.app.assistant.AssistantUploadStatus
import com.healthanalyzer.app.ui.AssistantServerSection
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantServerSectionTest {
    @get:Rule
    val rule = createComposeRule()

    private var saved: Pair<String, String>? = null
    private var disconnected = 0
    private var uploads = 0

    private fun show(
        settings: AssistantServerSettings = AssistantServerSettings(),
        status: AssistantUploadStatus = AssistantUploadStatus(),
        uploading: Boolean = false,
    ) = rule.setContent {
        HealthAnalyzerTheme {
            AssistantServerSection(
                settings = settings,
                status = status,
                uploading = uploading,
                onSave = { url, token -> saved = url to token },
                onDisconnect = { disconnected++ },
                onUploadNow = { uploads++ },
            )
        }
    }

    @Test
    fun notSetUp_saveNeedsAddressAndToken() {
        show()
        rule.onNodeWithTag("assistant_server_save").assertIsNotEnabled()
        rule.onNodeWithTag("assistant_server_upload").assertDoesNotExist()
        rule.onNodeWithTag("assistant_server_disconnect").assertDoesNotExist()
        rule.onNodeWithTag("assistant_server_url").performTextInput("https://ra.me.workers.dev/mcp")
        rule.onNodeWithTag("assistant_server_save").assertIsNotEnabled()
        rule.onNodeWithTag("assistant_server_token").performTextInput("secret-token-123456")
        rule.onNodeWithTag("assistant_server_save").assertIsEnabled().performClick()
        assertEquals("https://ra.me.workers.dev" to "secret-token-123456", saved)
    }

    @Test
    fun plainHttpAddress_isRefused() {
        show()
        rule.onNodeWithTag("assistant_server_url").performTextInput("http://ra.me.workers.dev")
        rule.onNodeWithTag("assistant_server_token").performTextInput("secret-token-123456")
        rule.onNodeWithText("Use the https:// address of your server").assertIsDisplayed()
        rule.onNodeWithTag("assistant_server_save").assertIsNotEnabled()
    }

    @Test
    fun shortToken_isRefusedWithHint() {
        show()
        rule.onNodeWithTag("assistant_server_url").performTextInput("https://ra.me.workers.dev")
        rule.onNodeWithTag("assistant_server_token").performTextInput("short")
        rule.onNodeWithText("At least 16 characters", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("assistant_server_save").assertIsNotEnabled()
    }

    @Test
    fun setUp_showsMcpAddressAndUploads() {
        show(settings = AssistantServerSettings("https://ra.me.workers.dev", hasToken = true))
        rule.onNodeWithTag("assistant_server_mcp_url").assertTextContains("https://ra.me.workers.dev/mcp")
        rule.onNodeWithText("Not uploaded yet.").assertIsDisplayed()
        // Nothing changed yet, so nothing to save.
        rule.onNodeWithTag("assistant_server_save").assertIsNotEnabled()
        rule.onNodeWithTag("assistant_server_upload").performClick()
        assertEquals(1, uploads)
        rule.onNodeWithTag("assistant_server_disconnect").performClick()
        assertEquals(1, disconnected)
    }

    @Test
    fun lastUpload_failureIsShown() {
        show(
            settings = AssistantServerSettings("https://ra.me.workers.dev", hasToken = true),
            status = AssistantUploadStatus(System.currentTimeMillis(), ok = false, text = "Server answered 401"),
        )
        rule.onNodeWithText("failed · Server answered 401", substring = true).assertIsDisplayed()
    }

    @Test
    fun whileUploading_buttonDisabled() {
        show(settings = AssistantServerSettings("https://ra.me.workers.dev", hasToken = true), uploading = true)
        rule.onNodeWithText("Uploading…").assertIsDisplayed()
        rule.onNodeWithTag("assistant_server_upload").assertIsNotEnabled()
        // No changing or dropping the server mid-upload.
        rule.onNodeWithTag("assistant_server_disconnect").assertIsNotEnabled()
    }
}
