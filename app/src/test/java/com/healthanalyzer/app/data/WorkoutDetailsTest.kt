package com.healthanalyzer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutDetailsTest {

    // ---- notes parsing ---- //

    @Test
    fun `one exercise per line with weight times reps`() {
        val parsed = StrengthNotes.parse(
            "Upper Press\n" +
                "Chest Press (Machine): 40.8 kg × 10, 64.6 kg × 8\n" +
                "Pull Up: × 8, × 6\n" +
                "Felt strong today.",
        )
        assertEquals(listOf("Chest Press (Machine)", "Pull Up"), parsed.exercises.map { it.name })
        assertEquals(listOf(WorkoutSet(40.8f, 10, text = "40.8 kg × 10"), WorkoutSet(64.6f, 8, text = "64.6 kg × 8")), parsed.exercises[0].sets)
        assertEquals(listOf(8, 6), parsed.exercises[1].setList.map { it.reps })
        assertEquals(listOf(null, null), parsed.exercises[1].setList.map { it.weightKg })
        assertEquals(listOf("Upper Press", "Felt strong today."), parsed.otherLines)
    }

    @Test
    fun `pounds become kilograms and other spellings are read`() {
        val sets = StrengthNotes.sets("90 lb x 10, 100lbs X 8; 12 reps @ 40 kg, 3 x 10 @ 50 kg, 60 s, 1:30, 20 kg × 45 s")
        assertEquals(40.82f, sets[0].weightKg!!, 0.01f)
        assertEquals(10, sets[0].reps)
        assertEquals(45.36f, sets[1].weightKg!!, 0.01f)
        assertEquals(8, sets[1].reps)
        assertEquals(40f, sets[2].weightKg!!, 0.001f)
        assertEquals(12, sets[2].reps)
        // "3 x 10 @ 50 kg" is three sets.
        assertEquals(List(3) { 50f to 10 }, sets.subList(3, 6).map { it.weightKg to it.reps })
        assertEquals(60, sets[6].durationSec)
        assertEquals(90, sets[7].durationSec)
        assertEquals(20f to 45, sets[8].weightKg to sets[8].durationSec)
    }

    @Test
    fun `decimal commas are numbers, not set separators`() {
        val parsed = StrengthNotes.parse("Bankdrücken: 40,8 kg × 10, 64,6 kg × 8")
        assertEquals(listOf(40.8f, 64.6f), parsed.exercises.single().setList.map { it.weightKg })
    }

    @Test
    fun `an exercise name followed by one set per line`() {
        val parsed = StrengthNotes.parse(
            """
            Squat (Barbell)
            Set 1: 60 kg × 10
            Set 2: 100 kg × 5
            2) 100 kg x 5

            Leg Press - Machine: 140 kg × 12
            • 1. 160 kg × 10
            Rest: 90 s
            Duration: 62 min
            """.trimIndent(),
        )
        assertEquals(listOf("Squat (Barbell)", "Leg Press - Machine"), parsed.exercises.map { it.name })
        assertEquals(listOf(10, 5, 5), parsed.exercises[0].setList.map { it.reps })
        assertEquals(listOf(140f, 160f), parsed.exercises[1].setList.map { it.weightKg })
        assertEquals(listOf("Rest: 90 s", "Duration: 62 min"), parsed.otherLines)
    }

    @Test
    fun `text without sets is no exercise and sets the parser can't read are kept as written`() {
        assertTrue(StrengthNotes.parse(null).exercises.isEmpty())
        assertEquals(listOf("Notes: felt strong, good pump"), StrengthNotes.parse("Notes: felt strong, good pump").otherLines)
        val mixed = StrengthNotes.parse("Farmer's Walk: 32 kg × 1, 2 × 32 kg for 40 m").exercises.single()
        assertEquals(listOf("32 kg × 1", "2 × 32 kg for 40 m"), mixed.setList.map { it.label() })
        assertFalse(mixed.setList[1].parsed)
    }

    @Test
    fun `remarks with a number are not exercises and huge numbers don't break the parser`() {
        val notes = """
            ID: 9999999999
            Workout: 202612101724
            RPE: 8
            Max HR: 155
            Started: 17:24
            Goal: stay under threshold, 20 min
            Squat: 99999999999 kg × 5
        """.trimIndent()
        val parsed = StrengthNotes.parse(notes)
        assertTrue(parsed.exercises.toString(), parsed.exercises.isEmpty())
        assertEquals(notes.lines(), parsed.otherLines)
    }

    @Test
    fun `numbered lists, sets times reps, timed sets and remarks after a set`() {
        val parsed = StrengthNotes.parse(
            """
            1. Bench Press: 60 kg × 10 (warm-up), 80 kg × 8 @ RPE 8
            2) Pull Up: 3 × 10
            3. Plank: 3 × 60 s
            4. Dead Hang: 2 x 1:00
            """.trimIndent(),
        )
        assertEquals(listOf("Bench Press", "Pull Up", "Plank", "Dead Hang"), parsed.exercises.map { it.name })
        assertEquals(listOf(60f to 10, 80f to 8), parsed.exercises[0].setList.map { it.weightKg to it.reps })
        assertEquals("60 kg × 10 (warm-up)", parsed.exercises[0].setList[0].text)
        assertEquals(List(3) { 10 }, parsed.exercises[1].setList.map { it.reps })
        assertEquals(List(3) { 60 }, parsed.exercises[2].setList.map { it.durationSec })
        assertEquals(List(2) { 60 }, parsed.exercises[3].setList.map { it.durationSec })
        // Without "reps" a big first number is more likely a weight without a unit: kept as written.
        assertFalse(StrengthNotes.sets("40 × 10").single().parsed)
    }

    @Test
    fun `sets are labelled and runs of equal sets folded for the AI`() {
        val chest = WorkoutExercise(
            "Chest Press (Machine)",
            listOf(WorkoutSet(40.8f, 10), WorkoutSet(64.6f, 8), WorkoutSet(64.6f, 8), WorkoutSet(64.6f, 8), WorkoutSet(64.6f, 6)),
        )
        assertEquals("40.8 kg × 10, 3 sets of 64.6 kg × 8, 64.6 kg × 6", WorkoutDetailsText.compactSets(chest))
        assertEquals("45 kg × 8", WorkoutSet(45.0001f, 8).label())
        assertEquals("× 12", WorkoutSet(reps = 12).label())
        assertEquals("1:30", WorkoutSet(durationSec = 90).label())
        assertEquals("2 min", WorkoutSet(durationSec = 120).label())
        val details = WorkoutDetails(exercises = listOf(chest, WorkoutExercise("Plank", listOf(WorkoutSet(durationSec = 60)))))
        assertEquals("Chest Press (Machine) 40.8 kg × 10, 3 sets of 64.6 kg × 8, 64.6 kg × 6; Plank 1 min", WorkoutDetailsText.exercisesLine(details))
        assertEquals("Chest Press (Machine), Plank", WorkoutDetailsText.exerciseNames(details))
    }

    // ---- joining Health Connect detail to stored workouts ---- //

    private fun workout(id: String, startMs: Long, type: String = "OTHER", title: String? = null, detailsJson: String? = null) =
        OtherWorkoutEntity(
            id = id, exerciseType = type, title = title, startEpochMs = startMs, endEpochMs = startMs + 3_720_000,
            zoneOffsetSec = -18_000, durationSec = 3_720, distanceM = null, calories = 350f, meanHeartRate = 88f,
            maxHeartRate = 121f, altitudeGain = null, sourceAppId = null, hrSeconds = null, detailsJson = detailsJson,
        )

    private val liftTracker = WorkoutDetails(
        recordId = "hc-1", appId = "com.example.lifttracker", appName = "Lift Tracker", exerciseType = "STRENGTH_TRAINING",
        title = "Upper Press", notes = "Chest Press (Machine): 40.8 kg × 10",
        exercises = listOf(WorkoutExercise("Chest Press (Machine)", listOf(WorkoutSet(40.8f, 10)))),
    )
    private val samsungMirror = WorkoutDetails(recordId = "hc-2", appId = "com.sec.android.app.shealth", exerciseType = "OTHER")

    @Test
    fun `Health Connect type and title fill in for a Samsung workout that only says other`() {
        val row = workout("samsung#0", 1_000)
        assertEquals("STRENGTH_TRAINING", OtherWorkoutDetails.shownType(row, liftTracker))
        assertEquals("Upper Press", OtherWorkoutDetails.shownTitle(row, liftTracker))
        assertEquals("HIKING", OtherWorkoutDetails.shownType(row.copy(exerciseType = "HIKING"), liftTracker))
        assertEquals("Morning", OtherWorkoutDetails.shownTitle(row.copy(title = "Morning"), liftTracker))
        assertEquals("OTHER", OtherWorkoutDetails.shownType(row, null))
    }

    @Test
    fun `detail is attached only when it adds something`() {
        val row = workout("samsung#0", 1_000)
        val attached = OtherWorkoutDetails.attach(row, liftTracker)
        assertNotNull(attached)
        assertEquals(liftTracker, OtherWorkoutDetails.of(attached!!))
        // The same detail again changes nothing; Samsung Health's own copy in Health Connect adds nothing.
        assertNull(OtherWorkoutDetails.attach(attached, liftTracker))
        assertNull(OtherWorkoutDetails.attach(row, samsungMirror))
        // Another session without exercises never replaces an exercise list.
        assertNull(OtherWorkoutDetails.attach(attached, liftTracker.copy(recordId = "hc-3", exercises = null, notes = "Hi")))
        // Nor does one whose segments give exercises without weights.
        val segmentsOnly = samsungMirror.copy(exercises = listOf(WorkoutExercise("Weightlifting", listOf(WorkoutSet(reps = 10)))))
        assertNull(OtherWorkoutDetails.attach(attached, segmentsOnly))
        // But weighted sets do replace a weightless list.
        val first = OtherWorkoutDetails.attach(row, segmentsOnly)!!
        assertEquals("hc-1", OtherWorkoutDetails.of(OtherWorkoutDetails.attach(first, liftTracker)!!)?.recordId)
        // An edit of the same session does.
        val edited = liftTracker.copy(title = "Upper Push")
        assertEquals("Upper Push", OtherWorkoutDetails.of(OtherWorkoutDetails.attach(attached, edited)!!)?.title)
        // An app that can't be looked up any more keeps the name stored before.
        val renamed = OtherWorkoutDetails.attach(attached, liftTracker.copy(appName = null, title = "Upper B"))!!
        assertEquals("Lift Tracker", OtherWorkoutDetails.of(renamed)?.appName)
    }

    @Test
    fun `a Samsung re-sync keeps the detail of its row or of the Health Connect copy it replaces`() {
        val json = liftTracker.encode()
        val stored = workout("samsung#0", 1_000, detailsJson = json)
        val copy = workout("hc:hc-9", 50_000_000 + 30_000, type = "STRENGTH_TRAINING", detailsJson = json)
        val incoming = listOf(
            // Re-read from Samsung Health: no detail of its own.
            workout("samsung#0", 1_000),
            // The Samsung copy of a workout first stored from Health Connect.
            workout("samsung#1", 50_000_000),
            // Unrelated, more than 2 minutes from any copy.
            workout("samsung#2", 90_000_000),
        )
        val kept = OtherWorkoutDetails.keepDetails(incoming, mapOf(stored.id to stored), listOf(copy), windowMs = 120_000)
        assertEquals(listOf(json, json, null), kept.map { it.detailsJson })
    }

    @Test
    fun `the richest Health Connect copy wins over the closest one`() {
        val mirror = workout("hc:mirror", 50_000_000 + 2_000, detailsJson = samsungMirror.copy(title = "Gym", notes = "x").encode())
        val lift = workout("hc:lift", 50_000_000 + 12_000, detailsJson = liftTracker.encode())
        val kept = OtherWorkoutDetails.keepDetails(listOf(workout("samsung#1", 50_000_000)), emptyMap(), listOf(mirror, lift), 120_000)
        assertEquals("hc-1", OtherWorkoutDetails.of(kept.single())?.recordId)
    }

    @Test
    fun `a short walk that starts at the same time is not the strength session`() {
        val walk = workout("samsung#walk", 0).copy(exerciseType = "WALKING", endEpochMs = 300_000, durationSec = 300)
        assertFalse(OtherWorkoutDetails.sameWorkout(walk.startEpochMs, walk.endEpochMs, 60_000, 60_000 + 3_720_000, 120_000))
        assertNull(OtherWorkoutDetails.match(listOf(walk), 60_000, 60_000 + 3_720_000, 120_000))
        val copy = workout("hc:x", 60_000, detailsJson = liftTracker.encode())
        assertNull(OtherWorkoutDetails.keepDetails(listOf(walk), emptyMap(), listOf(copy), 120_000).single().detailsJson)
    }

    @Test
    fun `the closest workout that overlaps is the match`() {
        val rows = listOf(workout("a", 0), workout("b", 100_000), workout("c", 400_000))
        assertEquals("b", OtherWorkoutDetails.match(rows, 90_000, 90_000 + 3_720_000, 120_000)?.id)
        assertNull(OtherWorkoutDetails.match(rows, 250_000, 250_000 + 3_720_000, 120_000))
    }
}
