package com.healthanalyzer.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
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
import com.healthanalyzer.app.data.StrapMerge
import com.healthanalyzer.app.data.StrapRecordingEntity
import com.healthanalyzer.app.samsung.SyncedRun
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

    private fun show(samples: List<Sample> = this.samples) {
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
    fun startsWithEverySeriesButWatchHr() {
        show()
        rule.onNodeWithTag("runChartPlot").assertIsDisplayed()
        rule.onNodeWithTag("runChartChip_PACE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_HEART_RATE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_CADENCE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_WATCH_HR").assertIsNotSelected()
        rule.onNodeWithTag("runChartSummary_PACE").assertTextContains("04'10\"/km", substring = true)
        rule.onNodeWithTag("runChartSummary_HEART_RATE").assertTextContains("150 bpm", substring = true)
        rule.onNodeWithTag("runChartSummary_CADENCE").assertTextContains("170 spm", substring = true)
        rule.onNodeWithTag("runChartSummary_WATCH_HR").assertDoesNotExist()
    }

    @Test
    fun eachUnitGetsItsOwnAxis() {
        show()
        rule.onNodeWithTag("runChartPlot")
            .assert(hasContentDescription("left axis /km", substring = true))
            .assert(hasContentDescription("right axis spm, bpm", substring = true))
        rule.onNodeWithTag("runChartChip_PACE").performClick()
        rule.onNodeWithTag("runChartPlot").assert(hasContentDescription("left axis", substring = true).not())
    }

    @Test
    fun watchChipAddsToTheOthers() {
        show()
        rule.onNodeWithTag("runChartChip_WATCH_HR").performClick()
        rule.onNodeWithTag("runChartChip_PACE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_HEART_RATE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_CADENCE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_WATCH_HR").assertIsSelected()
        rule.onNodeWithTag("runChartSummary_WATCH_HR").assertTextContains("140 bpm", substring = true)
    }

    @Test
    fun lastSeriesCannotBeTurnedOff() {
        show()
        rule.onNodeWithTag("runChartChip_PACE").performClick()
        rule.onNodeWithTag("runChartChip_HEART_RATE").performClick()
        rule.onNodeWithTag("runChartChip_CADENCE").performClick()
        rule.onNodeWithTag("runChartChip_CADENCE").assertIsSelected()
        rule.onNodeWithTag("runChartChip_PACE").assertIsNotSelected()
    }

    @Test
    fun tappingShowsValuesAtThatTime() {
        show()
        rule.onNodeWithTag("runChartPlot").performTouchInput { click(center) }
        rule.onNodeWithTag("runChartReadout")
            .assertTextContains("Heart rate 150 bpm", substring = true)
            .assertTextContains("Pace 04'10\"/km", substring = true)
            .assertTextContains("Cadence 170 spm", substring = true)
    }

    @Test
    fun strapHeartRateCarriesOnThroughWatchPause() {
        // Watch paused from 4:00 to 6:00; the strap recorded 110 bpm through it, 150 otherwise.
        val watch = samples.filter { (it.t - start) / 1000 !in 241..359 }
            .map { it.copy(hr = 140f, hrFromStrap = null, watchHr = null) }
        val strap = StrapRecordingEntity.of("ABC123", "Polar H10", start, 1, List(601) { if (it in 241..359) 110 else 150 }, nowMs = 0)
        val merged = StrapMerge.merge(SyncedRun(run, watch, emptyList()), listOf(strap))
        show(merged.samples)
        rule.onNodeWithTag("runChartPlot").performTouchInput { click(center) }
        rule.onNodeWithTag("runChartReadout")
            .assertTextContains("Heart rate 110 bpm", substring = true)
            // The watch logged nothing while paused, so there is no pace there.
            .assert(hasText("Pace", substring = true).not())
    }
}
