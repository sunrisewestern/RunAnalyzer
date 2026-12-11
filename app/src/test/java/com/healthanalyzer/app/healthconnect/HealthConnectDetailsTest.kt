package com.healthanalyzer.app.healthconnect

import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import com.healthanalyzer.app.data.WorkoutDetails
import com.healthanalyzer.app.data.WorkoutDetailsText
import com.healthanalyzer.app.data.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** Health Connect exercise sessions as a strength app writes them, mapped to [WorkoutDetails]. */
class HealthConnectDetailsTest {

    // ---- a session like Lift Tracker's "Upper Press" (5:24–6:26 p.m.) ---- //

    private val offset = ZoneOffset.ofHours(-5)
    private val start = Instant.parse("2026-12-09T22:24:00Z")
    private val end = Instant.parse("2026-12-09T23:26:00Z")
    private val liftTrackerNotes = """
        Chest Press (Machine): 40.8 kg × 10, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 6
        Incline Bench Press (Dumbbell): 45.4 kg × 8, 45.4 kg × 8, 45.4 kg × 8
        Barbell Close-grip Bench Press: 38.6 kg × 12, 38.6 kg × 12, 38.6 kg × 12
        Dumbbell One Arm Triceps Extension (On Bench): 13.6 kg × 15, 13.6 kg × 14, 13.6 kg × 14
        Cable Standing Up Straight Crossovers: 24.9 kg × 12, 24.9 kg × 10, 24.9 kg × 8
    """.trimIndent()

    private fun session(
        notes: String? = liftTrackerNotes,
        title: String? = "Upper Press",
        type: Int = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        segments: List<ExerciseSegment> = emptyList(),
        laps: List<ExerciseLap> = emptyList(),
    ) = ExerciseSessionRecord(
        startTime = start,
        startZoneOffset = offset,
        endTime = end,
        endZoneOffset = offset,
        metadata = Metadata.manualEntryWithId("hc-upper-press"),
        exerciseType = type,
        title = title,
        notes = notes,
        segments = segments,
        laps = laps,
    )

    private fun minutes(m: Long) = start.plusSeconds(m * 60)

    @Test
    fun `title, app and every exercise with its sets come from the session`() {
        val d = HealthConnectMapping.details(session(), appName = "Lift Tracker", appId = "com.example.lifttracker")

        assertEquals("hc-upper-press", d.recordId)
        assertEquals("com.example.lifttracker", d.appId)
        assertEquals("Lift Tracker", d.appLabel)
        assertEquals("STRENGTH_TRAINING", d.exerciseType)
        assertEquals("Upper Press", d.title)
        assertEquals(liftTrackerNotes, d.notes)
        assertNull(d.noteLines)
        assertNull(d.laps)

        assertEquals(
            listOf(
                "Chest Press (Machine)",
                "Incline Bench Press (Dumbbell)",
                "Barbell Close-grip Bench Press",
                "Dumbbell One Arm Triceps Extension (On Bench)",
                "Cable Standing Up Straight Crossovers",
            ),
            d.exerciseList.map { it.name },
        )
        assertEquals(listOf(5, 3, 3, 3, 3), d.exerciseList.map { it.setList.size })
        assertEquals(17, d.setCount)
        val chest = d.exerciseList.first().setList
        assertEquals(40.8f, chest[0].weightKg!!, 0.001f)
        assertEquals(10, chest[0].reps)
        assertEquals(64.6f, chest[4].weightKg!!, 0.001f)
        assertEquals(6, chest[4].reps)
        assertEquals(
            "40.8 kg × 10, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 8, 64.6 kg × 6",
            WorkoutDetailsText.allSets(d.exerciseList.first()),
        )
        assertEquals(listOf(14), d.exerciseList[3].setList.drop(2).map { it.reps })
    }

    @Test
    fun `the detail survives being stored as JSON`() {
        val d = HealthConnectMapping.details(session(), appName = "Lift Tracker", appId = "com.example.lifttracker")
        assertEquals(d, WorkoutDetails.decode(d.encode()))
        assertNull(WorkoutDetails.decode(null))
        assertNull(WorkoutDetails.decode("not json"))
    }

    @Test
    fun `segments give exercises with repetitions when the notes list none`() {
        val segments = listOf(
            ExerciseSegment(minutes(0), minutes(1), ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, repetitions = 10),
            ExerciseSegment(minutes(1), minutes(3), ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST),
            ExerciseSegment(minutes(3), minutes(4), ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, repetitions = 8),
            ExerciseSegment(minutes(5), minutes(6), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, repetitions = 5),
            ExerciseSegment(minutes(7), minutes(8), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK),
        )
        val d = HealthConnectMapping.details(session(notes = "Felt strong today", segments = segments), appName = null, appId = "com.example.app")

        assertEquals(listOf("Bench press", "Squat", "Plank"), d.exerciseList.map { it.name })
        assertEquals(listOf(10, 8), d.exerciseList[0].setList.map { it.reps })
        assertEquals(listOf(WorkoutSet(reps = 5)), d.exerciseList[1].setList)
        assertEquals(60, d.exerciseList[2].setList.single().durationSec)
        assertEquals(listOf("Felt strong today"), d.noteLines)
        assertEquals("com.example.app", d.appLabel)
    }

    @Test
    fun `exercises in the notes win over segments`() {
        val segments = listOf(ExerciseSegment(minutes(0), minutes(1), ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, repetitions = 10))
        val d = HealthConnectMapping.details(session(segments = segments), appName = "Lift Tracker")
        assertEquals("Chest Press (Machine)", d.exerciseList.first().name)
        assertEquals(5, d.exerciseList.size)
    }

    @Test
    fun `a session without notes or segments keeps its title, type and laps`() {
        val laps = listOf(ExerciseLap(minutes(0), minutes(2), Length.meters(50.0)), ExerciseLap(minutes(2), minutes(4), Length.meters(50.0)))
        val d = HealthConnectMapping.details(
            session(notes = "  ", title = null, type = ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, laps = laps),
            appName = " ",
            appId = "",
        )
        assertNull(d.notes)
        assertNull(d.title)
        assertNull(d.exercises)
        assertNull(d.appLabel)
        assertEquals("SWIMMING", d.exerciseType)
        assertEquals(2, d.laps)
    }

    @Test
    fun `segment names cover every Health Connect segment type`() {
        assertEquals("Unknown", HealthConnectMapping.segmentName(ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN))
        assertEquals("Bench press", HealthConnectMapping.segmentName(ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS))
        assertEquals("Lat pull-down", HealthConnectMapping.segmentName(ExerciseSegment.EXERCISE_SEGMENT_TYPE_LAT_PULL_DOWN))
        assertEquals("Leg press", HealthConnectMapping.segmentName(ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_PRESS))
        assertEquals("Weightlifting", HealthConnectMapping.segmentName(ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING))
        assertEquals("Yoga", HealthConnectMapping.segmentName(ExerciseSegment.EXERCISE_SEGMENT_TYPE_YOGA))
        assertTrue(HealthConnectMapping.segmentName(500).startsWith("Exercise"))
    }
}
