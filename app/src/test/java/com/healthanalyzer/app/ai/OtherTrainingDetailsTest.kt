package com.healthanalyzer.app.ai

import com.healthanalyzer.app.data.OtherWorkoutEntity
import com.healthanalyzer.app.data.WorkoutDetails
import com.healthanalyzer.app.data.WorkoutExercise
import com.healthanalyzer.app.data.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Other workouts in the AI context tell an upper-body lifting session from a leg day. */
class OtherTrainingDetailsTest {
    /** A Thursday. */
    private val today = LocalDate.of(2026, 12, 10)

    private fun workout(day: LocalDate, details: WorkoutDetails?, title: String? = null, type: String = "OTHER") = OtherWorkoutEntity(
        id = "$day-$type", exerciseType = type, title = title,
        startEpochMs = day.atTime(17, 24).toInstant(ZoneOffset.UTC).toEpochMilli(),
        endEpochMs = day.atTime(18, 26).toInstant(ZoneOffset.UTC).toEpochMilli(),
        zoneOffsetSec = 0, durationSec = 62 * 60L, distanceM = null, calories = 350f,
        meanHeartRate = 88f, maxHeartRate = 121f, altitudeGain = null, sourceAppId = "com.sec.android.app.shealth",
        hrSeconds = null, detailsJson = details?.encode(),
    )

    private val upperPress = WorkoutDetails(
        recordId = "hc-1", appId = "com.example.lifttracker", appName = "Lift Tracker", exerciseType = "STRENGTH_TRAINING",
        title = "Upper Press", notes = "…",
        exercises = listOf(
            WorkoutExercise("Chest Press (Machine)", listOf(WorkoutSet(40.8f, 10), WorkoutSet(64.6f, 8), WorkoutSet(64.6f, 8), WorkoutSet(64.6f, 8), WorkoutSet(64.6f, 6))),
            WorkoutExercise("Incline Bench Press (Dumbbell)", List(3) { WorkoutSet(45.4f, 8) }),
        ),
        noteLines = listOf("Felt strong"),
    )
    private val legDay = WorkoutDetails(
        appName = "Lift Tracker", exerciseType = "STRENGTH_TRAINING", title = "Legs",
        exercises = listOf(WorkoutExercise("Squat (Barbell)", List(4) { WorkoutSet(100f, 5) }), WorkoutExercise("Leg Press", listOf(WorkoutSet(160f, 10)))),
    )

    @Test fun `other training lists each session's exercises and sets`() {
        val text = TrainingLoad.otherTraining(
            listOf(workout(today.minusDays(1), upperPress), workout(today.minusDays(3), legDay), workout(today.minusDays(5), null)),
            28, today.minusDays(28),
        )
        println(text)
        assertTrue(text, text.contains("2026-12-09 17:24 | Strength training (Upper Press) | 1:02:00 | – | 88 | 121 | 350"))
        assertTrue(text, text.contains("  exercises (from Lift Tracker): Chest Press (Machine) 40.8 kg × 10, 3 sets of 64.6 kg × 8, 64.6 kg × 6; Incline Bench Press (Dumbbell) 3 sets of 45.4 kg × 8"))
        assertTrue(text, text.contains("  notes (from Lift Tracker): Felt strong"))
        assertTrue(text, text.contains("Strength training (Legs)"))
        assertTrue(text, text.contains("  exercises (from Lift Tracker): Squat (Barbell) 4 sets of 100 kg × 5; Leg Press 160 kg × 10"))
        assertTrue(text, text.contains("weight × reps"))
        // A workout without Health Connect detail stays as it was.
        assertTrue(text, text.contains("2026-12-05 17:24 | Other workout | 1:02:00"))
    }

    @Test fun `without any exercises there is no explanation line`() {
        val text = TrainingLoad.otherTraining(listOf(workout(today.minusDays(1), null, title = "Gym")), 28, today.minusDays(28))
        assertTrue(text, text.contains("| Gym | 1:02:00"))
        assertFalse(text, text.contains("weight × reps"))
    }

    @Test fun `labels use Health Connect's type and title`() {
        assertEquals("Strength training (Upper Press)", TrainingLoad.otherLabel(workout(today, upperPress)))
        assertEquals("Other workout", TrainingLoad.otherLabel(workout(today, null)))
        assertEquals("Hike", TrainingLoad.otherLabel(workout(today, upperPress, type = "HIKING")))
        assertEquals("Strength training", TrainingLoad.otherLabel(workout(today, upperPress.copy(title = "strength training"))))
    }

    @Test fun `plan review names the exercises of the day's session`() {
        val plan = listOf(com.healthanalyzer.app.ai.PlanWorkoutEntity(date = today.minusDays(2).toString(), type = "EASY", title = "Easy", distanceKm = 6f))
        val text = TrainingLoad.planReview(plan, emptyList(), 4, today = today, others = listOf(workout(today.minusDays(1), upperPress)))
        assertTrue(
            text,
            text.contains("2026-12-09 Wed | nothing planned | Strength training (Upper Press) 1:02:00, avg HR 88 [exercises: Chest Press (Machine), Incline Bench Press (Dumbbell)]"),
        )
    }
}
