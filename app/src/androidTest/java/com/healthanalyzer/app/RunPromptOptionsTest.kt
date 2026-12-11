package com.healthanalyzer.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.ui.RunPromptOptionsSection
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RunPromptOptionsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun bothSwitchesToggle() {
        val changes = mutableListOf<String>()
        rule.setContent {
            HealthAnalyzerTheme {
                var weather by remember { mutableStateOf(true) }
                var table by remember { mutableStateOf(true) }
                RunPromptOptionsSection(
                    weather = weather,
                    hrTable = table,
                    runHasGps = true,
                    enabled = true,
                    onWeatherChange = { weather = it; changes += "weather=$it" },
                    onHrTableChange = { table = it; changes += "table=$it" },
                )
            }
        }
        rule.onNodeWithText("Weather During the Run").assertIsDisplayed()
        rule.onNodeWithText("Open-Meteo", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Heart Rate Over Time").assertIsDisplayed()
        rule.onNodeWithText("up to 750 rows", substring = true).assertIsDisplayed()

        rule.onNodeWithTag("hr_table_switch").assertIsOn().performClick()
        rule.onNodeWithTag("hr_table_switch").assertIsOff()
        rule.onNodeWithTag("run_weather_switch").assertIsOn().performClick()
        rule.onNodeWithTag("run_weather_switch").assertIsOff()
        assertEquals(listOf("table=false", "weather=false"), changes)
    }

    @Test
    fun runWithoutGpsSaysSo() {
        rule.setContent {
            HealthAnalyzerTheme {
                RunPromptOptionsSection(
                    weather = true, hrTable = true, runHasGps = false, enabled = true,
                    onWeatherChange = {}, onHrTableChange = {},
                )
            }
        }
        rule.onNodeWithText("This run has no GPS", substring = true).assertIsDisplayed()
    }

    @Test
    fun baselinePromptDisablesBoth() {
        rule.setContent {
            HealthAnalyzerTheme {
                RunPromptOptionsSection(
                    weather = true, hrTable = true, runHasGps = true, enabled = false,
                    onWeatherChange = {}, onHrTableChange = {},
                )
            }
        }
        rule.onNodeWithTag("run_weather_switch").assertIsNotEnabled().assertIsOff()
        rule.onNodeWithTag("hr_table_switch").assertIsNotEnabled().assertIsOff()
    }
}
