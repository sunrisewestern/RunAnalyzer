package com.healthanalyzer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Other workouts without notes or exercises are activity the watch picked up, not training. */
class LoggedWorkoutTest {
    private fun workout(id: String, details: WorkoutDetails?) = OtherWorkoutEntity(
        id = id, exerciseType = "OTHER", title = null, startEpochMs = 0, endEpochMs = 3_600_000, zoneOffsetSec = 0,
        durationSec = 3600, distanceM = null, calories = null, meanHeartRate = 95f, maxHeartRate = 120f,
        altitudeGain = null, sourceAppId = "com.sec.android.app.shealth", hrSeconds = null, detailsJson = details?.encode(),
    )

    private val withNotes = workout("notes", WorkoutDetails(appName = "Lift Tracker", notes = "Squat (Barbell): 100 kg × 5"))
    private val withExercises = workout("exercises", WorkoutDetails(exercises = listOf(WorkoutExercise("Plank"))))
    private val titleOnly = workout("title", WorkoutDetails(title = "Workout", notes = "  "))
    private val noDetails = workout("none", null)

    @Test fun `sessions with notes or exercises are logged`() {
        assertTrue(OtherWorkoutDetails.isLogged(withNotes))
        assertTrue(OtherWorkoutDetails.isLogged(withExercises))
    }

    @Test fun `sessions without notes are left out`() {
        assertFalse(OtherWorkoutDetails.isLogged(titleOnly))
        assertFalse(OtherWorkoutDetails.isLogged(noDetails))
        assertEquals(
            listOf("notes", "exercises"),
            OtherWorkoutDetails.loggedOnly(listOf(withNotes, titleOnly, withExercises, noDetails)).map { it.id },
        )
    }
}
