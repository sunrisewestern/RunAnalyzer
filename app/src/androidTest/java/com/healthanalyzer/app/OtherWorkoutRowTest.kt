package com.healthanalyzer.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.data.OtherWorkoutDetails
import com.healthanalyzer.app.data.OtherWorkoutEntity
import com.healthanalyzer.app.healthconnect.HealthConnectMapping
import com.healthanalyzer.app.ui.OtherWorkoutRow
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset

/**
 * A strength session from Samsung Health (heart rate, "other" type) with the detail of its
 * Health Connect copy, as Lift Tracker writes it, on the Plan screen's day card. Fake data only.
 */
@RunWith(AndroidJUnit4::class)
class OtherWorkoutRowTest {
    @get:Rule
    val rule = createComposeRule()

    private val start = Instant.parse("2026-12-09T22:24:00Z")
    private val end = Instant.parse("2026-12-09T23:26:00Z")
    private val offset = ZoneOffset.ofHours(-5)

    private val liftTrackerSession = ExerciseSessionRecord(
        startTime = start,
        startZoneOffset = offset,
        endTime = end,
        endZoneOffset = offset,
        metadata = Metadata.manualEntryWithId("hc-upper-press"),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        title = "Upper Press",
        notes = """
            Chest Press (Machine): 40.8 kg × 10, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 6
            Incline Bench Press (Dumbbell): 45.4 kg × 8, 45.4 kg × 8, 45.4 kg × 8
            Barbell Close-grip Bench Press: 38.6 kg × 12, 38.6 kg × 12, 38.6 kg × 12
            Dumbbell One Arm Triceps Extension (On Bench): 13.6 kg × 15, 13.6 kg × 14, 13.6 kg × 14
            Cable Standing Up Straight Crossovers: 24.9 kg × 12, 24.9 kg × 10, 24.9 kg × 8
            Good session
        """.trimIndent(),
    )

    private val samsungRow = OtherWorkoutEntity(
        id = "samsung-uid#0", exerciseType = "OTHER", title = null,
        startEpochMs = start.toEpochMilli(), endEpochMs = end.toEpochMilli(), zoneOffsetSec = offset.totalSeconds,
        durationSec = 62 * 60L, distanceM = null, calories = 350f, meanHeartRate = 88f, maxHeartRate = 121f,
        altitudeGain = null, sourceAppId = "com.sec.android.app.shealth", hrSeconds = null,
    )

    private fun withDetails(): OtherWorkoutEntity {
        val details = HealthConnectMapping.details(liftTrackerSession, appName = "Lift Tracker", appId = "com.example.lifttracker")
        return requireNotNull(OtherWorkoutDetails.attach(samsungRow, details))
    }

    private fun show(workout: OtherWorkoutEntity) = rule.setContent { HealthAnalyzerTheme { OtherWorkoutRow(workout) } }

    @Test
    fun titleAppAndExerciseNamesShow() {
        show(withDetails())
        rule.onNodeWithTag("other_workout_title").assertTextEquals("Strength training • Upper Press")
        rule.onNodeWithTag("other_workout_facts").assertTextEquals("17:24–18:26 · 1:02:00 · avg 88 bpm · Lift Tracker")
        rule.onNodeWithTag("other_workout_names").assertTextEquals(
            "Chest Press (Machine), Incline Bench Press (Dumbbell), Barbell Close-grip Bench Press, " +
                "Dumbbell One Arm Triceps Extension (On Bench), Cable Standing Up Straight Crossovers",
        )
        rule.onNodeWithTag("other_workout_toggle").assertTextEquals("5 exercises · 17 sets · Show sets ▾")
        rule.onNodeWithTag("other_workout_notes").assertTextEquals("Good session")
        rule.onAllNodesWithTag("other_workout_exercise").assertCountEquals(0)
    }

    @Test
    fun tapShowsEverySetAndTapAgainHidesThem() {
        show(withDetails())
        rule.onNodeWithTag("other_workout_toggle").performClick()
        rule.onAllNodesWithTag("other_workout_exercise").assertCountEquals(5)
        rule.onNodeWithText("Chest Press (Machine)").assertIsDisplayed()
        rule.onNodeWithText("40.8 kg × 10, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 6").assertIsDisplayed()
        rule.onNodeWithText("Dumbbell One Arm Triceps Extension (On Bench)").assertIsDisplayed()
        rule.onNodeWithText("13.6 kg × 15, 13.6 kg × 14, 13.6 kg × 14").assertIsDisplayed()
        rule.onNodeWithText("24.9 kg × 12, 24.9 kg × 10, 24.9 kg × 8").assertIsDisplayed()
        rule.onNodeWithTag("other_workout_names").assertDoesNotExist()
        rule.onNodeWithTag("other_workout_toggle").assertTextEquals("5 exercises · 17 sets · Hide sets ▴")

        rule.onNodeWithTag("other_workout_toggle").performClick()
        rule.onAllNodesWithTag("other_workout_exercise").assertCountEquals(0)
        rule.onNodeWithTag("other_workout_names").assertIsDisplayed()
    }

    @Test
    fun workoutWithoutHealthConnectDetailShowsItsTotalsOnly() {
        show(samsungRow)
        rule.onNodeWithTag("other_workout_title").assertTextEquals("Other workout")
        rule.onNodeWithTag("other_workout_facts").assertTextEquals("17:24–18:26 · 1:02:00 · avg 88 bpm")
        rule.onNodeWithTag("other_workout_toggle").assertDoesNotExist()
        rule.onNodeWithTag("other_workout_notes").assertDoesNotExist()
    }
}
