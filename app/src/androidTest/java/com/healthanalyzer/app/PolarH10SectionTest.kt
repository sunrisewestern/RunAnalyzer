package com.healthanalyzer.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.polar.PolarH10State
import com.healthanalyzer.app.ui.PolarH10Section
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PolarH10SectionTest {
    @get:Rule
    val rule = createComposeRule()

    private val clicks = mutableListOf<String>()

    private fun show(state: PolarH10State, lastImport: String? = null, denied: Boolean = false) = rule.setContent {
        HealthAnalyzerTheme {
            PolarH10Section(
                state = state,
                lastImport = lastImport,
                bluetoothDenied = denied,
                onFind = { clicks += "find" },
                onStart = { clicks += "start" },
                onStopImport = { clicks += "stopImport" },
                onForget = { clicks += "forget" },
                onDismiss = { clicks += "dismiss" },
            )
        }
    }

    @Test
    fun noStrap_offersFind() {
        show(PolarH10State())
        rule.onNodeWithTag("polarH10Find").assertIsDisplayed().performClick()
        assertEquals(listOf("find"), clicks)
        rule.onNodeWithTag("polarH10Start").assertDoesNotExist()
    }

    @Test
    fun strapIdle_offersStartAndImport() {
        show(PolarH10State(deviceId = "ABC123", deviceName = "Polar H10 ABC123", batteryPercent = 80))
        rule.onNodeWithText("Polar H10 ABC123").assertIsDisplayed()
        rule.onNodeWithText("Battery 80%").assertIsDisplayed()
        rule.onNodeWithTag("polarH10Status").assertTextContains("Not recording")
        rule.onNodeWithTag("polarH10Start").performClick()
        rule.onNodeWithTag("polarH10Import").performClick()
        assertEquals(listOf("start", "stopImport"), clicks)
    }

    @Test
    fun recording_offersStopAndImport() {
        show(PolarH10State(deviceId = "ABC123", deviceName = "Polar H10", recordingSinceMs = 1_765_000_000_000L))
        rule.onNodeWithTag("polarH10Status").assertTextContains("Recording since", substring = true)
        rule.onNodeWithTag("polarH10Start").assertDoesNotExist()
        rule.onNodeWithTag("polarH10StopImport").performClick()
        assertEquals(listOf("stopImport"), clicks)
    }

    @Test
    fun busy_disablesActionsAndShowsProgress() {
        show(PolarH10State(deviceId = "ABC123", busy = true, progress = "Downloading the recording…"))
        rule.onNodeWithTag("polarH10Start").assertIsNotEnabled()
        rule.onNodeWithText("Downloading the recording…").assertIsDisplayed()
    }

    @Test
    fun outcomeAndLastImport_areShown() {
        show(
            PolarH10State(deviceId = "ABC123", message = "Imported 42 min of heart rate and updated 1 run."),
            lastImport = "Last import: 9 Dec 2026, 07:00, 42 min",
        )
        rule.onNodeWithText("Last import: 9 Dec 2026, 07:00, 42 min").assertIsDisplayed()
        rule.onNodeWithTag("polarH10Message").assertTextContains("updated 1 run", substring = true)
        rule.onNodeWithText("OK").performClick()
        assertEquals(listOf("dismiss"), clicks)
    }

    @Test
    fun deniedBluetooth_explainsWhy() {
        show(PolarH10State(), denied = true)
        rule.onNodeWithTag("polarH10Message").assertTextContains("Bluetooth permission", substring = true)
    }
}
