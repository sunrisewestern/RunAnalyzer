package com.healthanalyzer.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.polar.PolarH10State
import com.healthanalyzer.app.ui.SettingsLayer
import com.healthanalyzer.app.ui.SystemStatusCard
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SystemStatusCardTest {
    @get:Rule
    val rule = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun show(strap: PolarH10State = PolarH10State()) = rule.setContent {
        HealthAnalyzerTheme {
            SystemStatusCard(
                maxHeartRate = 190,
                customZones = false,
                providerCount = 2,
                promptCount = 5,
                runCount = 42,
                garminConnected = false,
                strap = strap,
                onNavigate = { opened += it.name },
                onOpenPolar = { opened += "polar" },
            )
        }
    }

    @Test
    fun tiles_openTheirSettings() {
        show()
        rule.onNodeWithTag("statusTileProfile").performClick()
        rule.onNodeWithTag("statusTileAi").performClick()
        rule.onNodeWithTag("statusTileData").performClick()
        rule.onNodeWithTag("statusTileSecurity").performClick()
        rule.onNodeWithTag("statusTilePolar").performClick()
        assertEquals(
            listOf(
                SettingsLayer.ATHLETE_PROFILE.name,
                SettingsLayer.AI_CONFIG.name,
                SettingsLayer.DATA_INTEGRATIONS.name,
                SettingsLayer.BACKUP_RESTORE.name,
                "polar",
            ),
            opened,
        )
    }

    @Test
    fun tiles_showSummaries() {
        show()
        rule.onNodeWithText("190 bpm max").assertIsDisplayed()
        rule.onNodeWithText("2 provider(s)").assertIsDisplayed()
        rule.onNodeWithText("42 runs").assertIsDisplayed()
    }

    @Test
    fun polarTile_withoutStrap_invitesSetup() {
        show()
        rule.onNodeWithTag("statusTilePolar")
            .assertTextContains("Not set up", substring = true)
            .assertTextContains("Tap to find your chest strap", substring = true)
    }

    @Test
    fun polarTile_showsStrapAndRecording() {
        show(PolarH10State(deviceId = "ABC123", deviceName = "Polar H10 ABC123", recordingSinceMs = 1_765_000_000_000L))
        rule.onNodeWithTag("statusTilePolar")
            .assertTextContains("Polar H10 ABC123", substring = true)
            .assertTextContains("Recording since", substring = true)
    }

    @Test
    fun polarTile_idleShowsBattery() {
        show(PolarH10State(deviceId = "ABC123", deviceName = "Polar H10", batteryPercent = 70))
        rule.onNodeWithTag("statusTilePolar").assertTextContains("Not recording · battery 70%", substring = true)
    }
}
