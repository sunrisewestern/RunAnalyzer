package com.healthanalyzer.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.ai.PlanWorkoutEntity
import com.healthanalyzer.app.data.RunEntity
import com.healthanalyzer.app.data.WeeklyProgress
import com.healthanalyzer.app.ui.WeeklyProgressCard
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class WeeklyProgressTest {
    @get:Rule
    val rule = createComposeRule()

    /** A Thursday; its week starts Monday 7 Dec. */
    private val today = LocalDate.of(2026, 12, 10)

    private fun run(id: String, start: LocalDateTime, km: Double, minutes: Long, hr: Float?) = RunEntity(
        id = id, dataPointUid = id, exerciseType = "RUNNING",
        startEpochMs = start.toInstant(ZoneOffset.UTC).toEpochMilli(),
        endEpochMs = start.plusMinutes(minutes).toInstant(ZoneOffset.UTC).toEpochMilli(),
        zoneOffsetSec = 0, title = null, durationSec = minutes * 60, distanceM = (km * 1000).toFloat(),
        calories = 0f, meanHeartRate = hr, maxHeartRate = null, minHeartRate = null, meanSpeed = null,
        maxSpeed = null, meanCadence = null, maxCadence = null, altitudeGain = null, altitudeLoss = null,
        maxAltitude = null, minAltitude = null, meanPower = null, maxPower = null, vo2Max = null,
        stepCount = null, sampleCount = 0, routePointCount = 0, sourceAppId = null, sourceDeviceId = null,
        updatedEpochMs = null,
    )

    private val runs = listOf(
        // Week of 23 Nov: 8 km. Week of 30 Nov: nothing. This week: 5 + 7.5 km in 75 min.
        run("a", LocalDateTime.of(2026, 11, 25, 7, 0), km = 8.0, minutes = 48, hr = 145f),
        run("b", LocalDateTime.of(2026, 12, 8, 7, 0), km = 5.0, minutes = 30, hr = 140f),
        run("c", LocalDateTime.of(2026, 12, 10, 7, 0), km = 7.5, minutes = 45, hr = 150f),
    )
    private val workouts = listOf(
        PlanWorkoutEntity(date = "2026-12-08", type = "EASY", title = "Easy", distanceKm = 6f),
        PlanWorkoutEntity(date = "2026-12-13", type = "LONG", title = "Long", distanceKm = 14f),
        PlanWorkoutEntity(date = "2026-12-15", type = "EASY", title = "Easy", distanceKm = 8f),
    )

    private fun show(runs: List<RunEntity>, workouts: List<PlanWorkoutEntity>, pastWeeks: Int = 4) {
        val weeks = WeeklyProgress.build(runs, workouts, today, pastWeeks = pastWeeks)
        rule.setContent { HealthAnalyzerTheme { WeeklyProgressCard(weeks, today) } }
    }

    @Test
    fun showsThisWeekDoneVsPlanned() {
        show(runs, workouts)
        rule.onNodeWithTag("weeklyProgressChart").assertIsDisplayed()
        rule.onNodeWithTag("weeklyProgressEmpty").assertDoesNotExist()
        rule.onNodeWithText("Weekly progress").assertIsDisplayed()
        rule.onNodeWithText("Planned").assertIsDisplayed()
        rule.onNodeWithTag("weeklyChip_DISTANCE").assertIsSelected()
        rule.onNodeWithTag("weeklyProgressReadout")
            .assertTextContains("This week", substring = true)
            .assertTextContains("12.5 of 20 km planned", substring = true)
            .assertTextContains("2 runs", substring = true)
            .assertTextContains("1h 15m", substring = true)
            .assertTextContains("6'00\"/km", substring = true)
    }

    @Test
    fun chartListsEveryWeekIncludingEmptyAndPlannedOnes() {
        show(runs, workouts)
        rule.onNodeWithTag("weeklyProgressChart").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(
                    "Distance per week in km, 5 weeks: 16 Nov 0, 23 Nov 8, 30 Nov 0, 7 Dec 12.5 of 20 planned, 14 Dec 0 of 8 planned",
                ),
            ),
        )
    }

    @Test
    fun tappingAWeekShowsIt() {
        show(runs, workouts)
        // 5 weeks; the second slot from the left is the week of 23 Nov.
        rule.onNodeWithTag("weeklyProgressChart").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(32.dp.toPx() + (width - 32.dp.toPx()) * 0.3f, centerY))
        }
        rule.onNodeWithTag("weeklyProgressReadout")
            .assertTextContains("Week of 23 Nov", substring = true)
            .assertTextContains("8 km", substring = true)
            .assertTextContains("1 run", substring = true)
            .assertTextContains("145 bpm", substring = true)
    }

    @Test
    fun runsChipSwitchesTheMetric() {
        show(runs, workouts)
        rule.onNodeWithTag("weeklyChip_RUNS").performClick()
        rule.onNodeWithTag("weeklyChip_RUNS").assertIsSelected()
        rule.onNodeWithTag("weeklyChip_DISTANCE").assertIsNotSelected()
        rule.onNodeWithText("Planned").assertDoesNotExist()
        rule.onNodeWithTag("weeklyProgressChart").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf("Runs per week, 5 weeks: 16 Nov 0, 23 Nov 1, 30 Nov 0, 7 Dec 2, 14 Dec 0"),
            ),
        )
    }

    @Test
    fun emptyStateWithoutRunsOrPlan() {
        show(emptyList(), emptyList())
        rule.onNodeWithTag("weeklyProgress").assertIsDisplayed()
        rule.onNodeWithTag("weeklyProgressEmpty")
            .assertIsDisplayed()
            .assertTextContains("No runs in the last 4 weeks yet", substring = true)
        rule.onNodeWithTag("weeklyProgressChart").assertDoesNotExist()
    }
}
