package com.healthanalyzer.app

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.data.HeartRateComparison
import com.healthanalyzer.app.data.Sample
import com.healthanalyzer.app.ui.CompareHeartRateOption
import com.healthanalyzer.app.ui.HeartRateCompareCard
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeartRateCompareTest {
    @get:Rule
    val rule = createComposeRule()

    /** Ten minutes: strap 150 throughout; watch 120 for 2 minutes, then 148. */
    private val comparison = HeartRateComparison.of(
        (0 until 600 step 5).map { second ->
            Sample(
                t = 1_765_000_000_000L + second * 1000L, hr = 150f, cadence = null, speed = null, power = null,
                hrFromStrap = true, watchHr = if (second < 120) 120f else 148f,
            )
        },
        runStartMs = 1_765_000_000_000L,
    )!!

    @Test
    fun card_showsBothDevicesAndAgreement() {
        rule.setContent {
            HealthAnalyzerTheme { HeartRateCompareCard(comparison, "Polar H10", "the Samsung watch") }
        }
        rule.onNodeWithTag("hrCompareAverage").assertTextContains("Strap 150", substring = true)
        rule.onNodeWithTag("hrCompareMax").assertTextContains("Watch 148 bpm", substring = true)
        rule.onNodeWithTag("hrCompareAgreement").assertTextContains("80% of the time", substring = true)
    }

    @Test
    fun analyzeSwitch_togglesComparison() {
        val changes = mutableListOf<Boolean>()
        rule.setContent {
            HealthAnalyzerTheme {
                Column {
                    CompareHeartRateOption(checked = false, enabled = true, strapName = "Polar H10", onCheckedChange = { changes += it })
                }
            }
        }
        rule.onNodeWithText("Compare Strap & Watch HR").assertIsDisplayed()
        rule.onNodeWithTag("compare_hr_switch").assertIsOff().performClick()
        assertEquals(listOf(true), changes)
    }

    @Test
    fun analyzeSwitch_disabledWithoutRunPrompt() {
        rule.setContent {
            HealthAnalyzerTheme {
                CompareHeartRateOption(checked = true, enabled = false, strapName = "Polar H10", onCheckedChange = {})
            }
        }
        rule.onNodeWithTag("compare_hr_switch").assertIsNotEnabled().assertIsOff()
        rule.onNodeWithText("Needs a prompt that analyzes a run").assertIsDisplayed()
    }
}
