package com.healthanalyzer.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.data.RunChartData
import com.healthanalyzer.app.data.RunEntity
import com.healthanalyzer.app.data.RunSeries
import com.healthanalyzer.app.data.Sample
import com.healthanalyzer.app.ui.RunChartCard
import com.healthanalyzer.app.ui.runChartSummaries
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RunChartTest {
    @get:Rule
    val rule = createComposeRule()

    private val start = 1_765_000_000_000L

    /** 10 minutes at 4 m/s (4'10"/km); strap 150 bpm, watch 140 bpm. */
    private val run = RunEntity(
        id = "run", dataPointUid = "u", exerciseType = "RUNNING",
        startEpochMs = start, endEpochMs = start + 600_000, zoneOffsetSec = 0, title = null,
        durationSec = 600, distanceM = 2400f, calories = 100f,
        meanHeartRate = 150f, maxHeartRate = 150f, minHeartRate = 150f,
        meanSpeed = 4f, maxSpeed = null, meanCadence = 170f, maxCadence = 180f, altitudeGain = null,
        altitudeLoss = null, maxAltitude = null, minAltitude = null, meanPower = null, maxPower = null,
        vo2Max = null, stepCount = null, sampleCount = 121, routePointCount = 0,
        sourceAppId = null, sourceDeviceId = null, updatedEpochMs = null, heartRateSource = "Polar H10",
    )
    private val samples = (0..600 step 5).map {
        Sample(t = start + it * 1000L, hr = 150f, cadence = 170f, speed = 4f, power = null, hrFromStrap = true, watchHr = 140f)
    }

    private fun show() {
        val data = RunChartData.build(run, samples, emptyList())
        rule.setContent {
            HealthAnalyzerTheme {
                RunChartCard(
                    data = data,
                    zoneStarts = listOf(114f, 133f, 152f, 171f),
                    summaries = runChartSummaries(data, run, null),
                )
            }
        }
    }

    @Test
    fun startsWithPaceAndHeartRate() {
        show()
        rule.onNodeWithTag("runChartPlot").assertIsDisplayed()
        rule.onNodeWithTag("runChartChip_PACE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_HEART_RATE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_WATCH_HR").assertIsNotSelected()
        rule.onNodeWithTag("runChartSummary_PACE").assertTextContains("04'10\"/km", substring = true)
        rule.onNodeWithTag("runChartSummary_HEART_RATE").assertTextContains("150 bpm", substring = true)
        rule.onNodeWithTag("runChartSummary_WATCH_HR").assertDoesNotExist()
    }

    @Test
    fun watchChipReplacesOldestSeries() {
        show()
        rule.onNodeWithTag("runChartChip_WATCH_HR").performClick()
        rule.onNodeWithTag("runChartChip_PACE").assertIsNotSelected()
        rule.onNodeWithTag("runChartChip_HEART_RATE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_WATCH_HR").assertIsSelected()
        rule.onNodeWithTag("runChartSummary_WATCH_HR").assertTextContains("140 bpm", substring = true)
    }

    @Test
    fun lastSeriesCannotBeTurnedOff() {
        show()
        rule.onNodeWithTag("runChartChip_PACE").performClick()
        rule.onNodeWithTag("runChartChip_HEART_RATE").performClick()
        rule.onNodeWithTag("runChartChip_HEART_RATE").assertIsSelected()
    }

    @Test
    fun tappingShowsValuesAtThatTime() {
        show()
        rule.onNodeWithTag("runChartPlot").performTouchInput { click(center) }
        rule.onNodeWithTag("runChartReadout")
            .assertTextContains("Heart rate 150 bpm", substring = true)
            .assertTextContains("Pace 04'10\"/km", substring = true)
    }
}
