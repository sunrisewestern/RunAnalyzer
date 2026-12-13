package com.healthanalyzer.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TrainingPlanTest {
    private val start = LocalDate.of(2026, 11, 9)
    private val end = LocalDate.of(2026, 11, 22)

    @Test
    fun parsesObjectInsideFencesAndProse() {
        val reply = """
            Here is your plan:
            ```json
            {"summary": "Build **gently**.", "workouts": [
              {"date": "2026-11-12", "type": "tempo", "title": "Tempo 6 km", "distance_km": "6,5 km", "duration_min": 40.4,
               "target": "5'30\"/km · HR 155–165", "notes": "2 km warm-up {then} 3 km steady"},
              {"date": "2026-11-10", "type": "Easy", "title": "", "distance_km": 8, "duration_min": null},
              {"date": "2026-11-11", "type": "rest", "title": "Rest"},
              {"date": "2026-11-15T00:00:00", "type": "long run", "title": "Long 14", "distance_km": 14.0}
            ]}
            ```
            Good luck!
        """.trimIndent()
        val p = TrainingPlan.parse(reply, start, end, nowEpochMs = 5)

        assertEquals("Build **gently**.", p.summary)
        assertEquals(listOf("2026-11-10", "2026-11-12", "2026-11-15"), p.workouts.map { it.date })
        val easy = p.workouts[0]
        assertEquals(WorkoutType.EASY, easy.workoutType)
        assertEquals("Easy run", easy.title)
        assertEquals(8f, easy.distanceKm)
        assertNull(easy.durationMin)
        val tempo = p.workouts[1]
        assertEquals(WorkoutType.TEMPO, tempo.workoutType)
        assertEquals(6.5f, tempo.distanceKm)
        assertEquals(40, tempo.durationMin)
        assertEquals("5'30\"/km · HR 155–165", tempo.target)
        assertEquals(5L, tempo.createdEpochMs)
        assertEquals(WorkoutType.LONG, p.workouts[2].workoutType)
    }

    @Test
    fun acceptsBareArrayAndDropsDatesOutsideThePeriod() {
        val reply = """[
            {"date": "2026-11-08", "type": "easy", "distance_km": 5},
            {"date": "2026-11-09", "type": "intervals", "distance_km": 7},
            {"date": "not a date", "type": "easy"},
            {"date": "2026-11-23", "type": "easy", "distance_km": 5}
        ]"""
        val p = TrainingPlan.parse(reply, start, end)
        assertEquals(listOf("2026-11-09"), p.workouts.map { it.date })
        assertEquals(WorkoutType.INTERVALS, p.workouts.single().workoutType)
        assertEquals("", p.summary)
    }

    @Test
    fun rejectsCutOffOrEmptyReplies() {
        assertThrows(PlanParseException::class.java) {
            TrainingPlan.parse("""{"summary": "x", "workouts": [{"date": "2026-11-10", "type": "easy", "dist""", start, end)
        }
        assertThrows(PlanParseException::class.java) { TrainingPlan.parse("  ", start, end) }
        assertThrows(PlanParseException::class.java) { TrainingPlan.parse("""{"summary": "x", "workouts": []}""", start, end) }
    }

    @Test
    fun periodIsWholeWeeksFromMonday() {
        val thursday = LocalDate.of(2026, 11, 12)
        assertEquals(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 11, 22), TrainingPlan.period(thursday, 1))
        assertEquals(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 12, 6), TrainingPlan.period(thursday, 3))
        assertEquals(thursday to LocalDate.of(2026, 11, 22), TrainingPlan.period(thursday, 1, fromToday = true))
        val monday = LocalDate.of(2026, 11, 9)
        assertEquals(monday to LocalDate.of(2026, 11, 15), TrainingPlan.period(monday, 1))
        val sunday = LocalDate.of(2026, 11, 15)
        assertEquals(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 11, 22), TrainingPlan.period(sunday, 1))
    }

    @Test
    fun promptListsEveryDateWithItsWeekday() {
        val prompt = TrainingPlan.userTemplate(PlanRequest("Sub-55 10 km", 2, 4), start, start, end)
        assertTrue("Mon 2026-11-09, Tue 2026-11-10" in prompt)
        assertTrue("Sun 2026-11-22\n" in prompt)
        assertTrue("2026-11-23" !in prompt)
        assertTrue(prompt, "2 whole week(s), Monday to Sunday, from 2026-11-09 to 2026-11-22 inclusive, with about 4 runs in each week" in prompt)
        assertTrue("{{recent_runs:28}}" in prompt && "{{language}}" in prompt)
    }

    @Test
    fun promptFromMidWeekStartsNextMondayAndShowsWhatStays() {
        val thursday = LocalDate.of(2026, 11, 12)
        val (from, to) = TrainingPlan.period(thursday, 1)
        val kept = listOf(PlanWorkoutEntity(date = "2026-11-13", type = "EASY", title = "Easy 3.5 km", distanceKm = 3.5f))
        val prompt = TrainingPlan.userTemplate(PlanRequest("", 1, 3), thursday, from, to, kept)
        assertTrue(prompt, "Today is 2026-11-12 (Thu)." in prompt)
        assertTrue(prompt, "Do not plan anything before 2026-11-16" in prompt)
        assertTrue(prompt, "Fri 2026-11-13: Easy 3.5 km, 3.5 km" in prompt)
        assertTrue(prompt, "Mon 2026-11-16, Tue 2026-11-17" in prompt)
        assertTrue(prompt, "Sat 2026-11-14" !in prompt)

        val (fromToday, _) = TrainingPlan.period(thursday, 1, fromToday = true)
        val withRest = TrainingPlan.userTemplate(PlanRequest("", 1, 3, fromToday = true), thursday, fromToday, to)
        assertTrue(withRest, "Also plan the rest of the current week, 2026-11-12 to 2026-11-15" in withRest)
        assertTrue(withRest, "Thu 2026-11-12, Fri 2026-11-13" in withRest)
    }

    @Test
    fun revisePromptCarriesThePlanAndItsAnswerParsesBack() {
        val plan = listOf(
            PlanWorkoutEntity(date = "2026-11-13", type = "EASY", title = "Easy 3.5 km", distanceKm = 3.5f, durationMin = 22, target = "HR < 141", notes = "relaxed"),
            PlanWorkoutEntity(date = "2026-11-15", type = "LONG", title = "Long 4.5 km", distanceKm = 4.5f),
        )
        val thursday = LocalDate.of(2026, 11, 12)
        val sunday = LocalDate.of(2026, 11, 15)
        val prompt = TrainingPlan.reviseTemplate("Dinner on Friday, move that run", thursday, thursday, sunday, plan, "Sub-2:00 half", listOf("Shorter long run"))
        assertTrue(prompt, "What I want changed now: Dinner on Friday, move that run" in prompt)
        assertTrue(prompt, "- Shorter long run" in prompt)
        assertTrue(prompt, "\"date\": \"2026-11-13\"" in prompt && "\"weekday\": \"Fri\"" in prompt)
        assertTrue(prompt, "Thu 2026-11-12, Fri 2026-11-13, Sat 2026-11-14, Sun 2026-11-15" in prompt)

        // The JSON given to the model is in the shape it must answer with.
        val back = TrainingPlan.parse("""{"summary": "moved", "workouts": ${TrainingPlan.toJson(plan)}}""", thursday, sunday)
        assertEquals(plan.map { it.copy(createdEpochMs = 0) }, back.workouts)
        assertEquals("moved", back.summary)
    }

    @Test
    fun editingOneWorkoutKeepsItsDayAndWhatTheAnswerLeavesOut() {
        val tempo = PlanWorkoutEntity(
            id = 7, date = "2026-11-12", type = "TEMPO", title = "Tempo 6 km", distanceKm = 6f, durationMin = 40,
            target = "5'30\"/km", notes = "2 km warm-up", createdEpochMs = 5,
        )
        val long = PlanWorkoutEntity(id = 8, date = "2026-11-15", type = "LONG", title = "Long 14 km", distanceKm = 14f)
        val prompt = TrainingPlan.editTemplate("Easier please", start, tempo, listOf(long), "Sub-55 10 km")
        assertTrue(prompt, "What I want changed: Easier please" in prompt)
        assertTrue(prompt, "- Sun 2026-11-15: Long 14 km, 14.0 km" in prompt)
        assertTrue(prompt, "\"title\": \"Tempo 6 km\"" in prompt)

        val reply = """```json
            {"summary": "Easier.", "workout": {"date": "2026-11-20", "type": "easy", "title": "Easy 5 km", "distance_km": 5, "duration_min": null}}
        ```"""
        val edit = TrainingPlan.parseEdit(reply, tempo)
        assertEquals("Easier.", edit.summary)
        assertEquals(tempo.copy(type = "EASY", title = "Easy 5 km", distanceKm = 5f, durationMin = null), edit.workout)

        assertThrows(PlanParseException::class.java) { TrainingPlan.parseEdit("""{"summary": "x", "workout": {"type": "ea""", tempo) }
        assertThrows(PlanParseException::class.java) { TrainingPlan.parseEdit("""{"workout": {"type": "rest", "title": "Rest"}}""", tempo) }
    }

    @Test
    fun plannedKmSumsTheWeek() {
        val w = listOf(
            PlanWorkoutEntity(date = "2026-11-09", type = "EASY", title = "a", distanceKm = 5f),
            PlanWorkoutEntity(date = "2026-11-15", type = "LONG", title = "b", distanceKm = 12.5f),
            PlanWorkoutEntity(date = "2026-11-16", type = "EASY", title = "c", distanceKm = 6f),
            PlanWorkoutEntity(date = "2026-11-12", type = "CROSS", title = "d"),
        )
        assertEquals(17.5, TrainingPlan.plannedKm(w, start, LocalDate.of(2026, 11, 15)), 1e-6)
    }
}
