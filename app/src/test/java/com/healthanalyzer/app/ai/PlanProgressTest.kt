package com.healthanalyzer.app.ai

import com.healthanalyzer.app.ai.PlanProgress.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Planned workouts count as done when the run happens later in the same week. */
class PlanProgressTest {
    /** Monday 7 Dec 2026 … Sunday 13 Dec. */
    private val monday = LocalDate.of(2026, 12, 7)
    private val tuesday = monday.plusDays(1)
    private val wednesday = monday.plusDays(2)
    private val thursday = monday.plusDays(3)
    private val friday = monday.plusDays(4)
    private val saturday = monday.plusDays(5)

    private var nextId = 1L
    private fun planned(day: LocalDate, type: WorkoutType = WorkoutType.EASY) =
        PlanWorkoutEntity(id = nextId++, date = day.toString(), type = type.name, title = "${type.short} ${day.dayOfWeek}")

    @Test fun `a run on the planned day counts`() {
        val easy = planned(monday)
        val result = PlanProgress.compute(listOf(easy), setOf(monday), emptySet(), today = wednesday)
        assertEquals(PlanProgress.Status(State.DONE, monday), result.status(easy))
    }

    @Test fun `a run a day later counts for the missed session`() {
        val easy = planned(monday)
        val tempo = planned(thursday, WorkoutType.TEMPO)
        val result = PlanProgress.compute(listOf(easy, tempo), setOf(tuesday), emptySet(), today = wednesday)
        assertEquals(PlanProgress.Status(State.DONE_OTHER_DAY, tuesday), result.status(easy))
        assertEquals(State.PLANNED, result.status(tempo)!!.state)
        assertEquals(listOf(easy), result.countedFor[tuesday])
    }

    @Test fun `a run on a day with its own session counts for that one`() {
        val easy = planned(monday)
        val intervals = planned(tuesday, WorkoutType.INTERVALS)
        val result = PlanProgress.compute(listOf(easy, intervals), setOf(tuesday), emptySet(), today = wednesday)
        assertEquals(State.MISSED, result.status(easy)!!.state)
        assertEquals(State.DONE, result.status(intervals)!!.state)
    }

    @Test fun `each run stands in for the closest earlier missed session`() {
        val monRun = planned(monday)
        val wedRun = planned(wednesday)
        val result = PlanProgress.compute(listOf(monRun, wedRun), setOf(thursday, friday), emptySet(), today = saturday)
        assertEquals(PlanProgress.Status(State.DONE_OTHER_DAY, thursday), result.status(wedRun))
        assertEquals(PlanProgress.Status(State.DONE_OTHER_DAY, friday), result.status(monRun))
    }

    @Test fun `runs don't reach into another week or forward`() {
        val lastSunday = planned(monday.minusDays(1), WorkoutType.LONG)
        val saturdayLong = planned(saturday, WorkoutType.LONG)
        val result = PlanProgress.compute(listOf(lastSunday, saturdayLong), setOf(monday), emptySet(), today = tuesday)
        assertEquals(State.MISSED, result.status(lastSunday)!!.state)
        assertEquals(State.PLANNED, result.status(saturdayLong)!!.state)
        assertTrue(result.countedFor.isEmpty())
    }

    @Test fun `cross training is done by a logged session that day or later in the week`() {
        val gymTue = planned(tuesday, WorkoutType.CROSS)
        val gymThu = planned(thursday, WorkoutType.CROSS)
        val result = PlanProgress.compute(listOf(gymTue, gymThu), emptySet(), setOf(wednesday, thursday), today = friday)
        assertEquals(PlanProgress.Status(State.DONE_OTHER_DAY, wednesday), result.status(gymTue))
        assertEquals(PlanProgress.Status(State.DONE, thursday), result.status(gymThu))
    }

    @Test fun `a run on a cross-training day counts for a missed run first`() {
        val easy = planned(monday)
        val gym = planned(tuesday, WorkoutType.CROSS)
        val result = PlanProgress.compute(listOf(easy, gym), setOf(tuesday), emptySet(), today = wednesday)
        assertEquals(PlanProgress.Status(State.DONE_OTHER_DAY, tuesday), result.status(easy))
        assertEquals(State.MISSED, result.status(gym)!!.state)

        val alone = PlanProgress.compute(listOf(gym), setOf(tuesday), emptySet(), today = wednesday)
        assertEquals(State.DONE, alone.status(gym)!!.state)
    }

    @Test fun `one run doesn't also tick off cross training planned the same day`() {
        val easy = planned(tuesday)
        val gym = planned(tuesday, WorkoutType.CROSS)
        val result = PlanProgress.compute(listOf(easy, gym), setOf(tuesday), emptySet(), today = wednesday)
        assertEquals(State.DONE, result.status(easy)!!.state)
        assertEquals(State.MISSED, result.status(gym)!!.state)
    }

    @Test fun `a run on a cross day leaves the later gym session for an earlier cross day`() {
        val gymMon = planned(monday, WorkoutType.CROSS)
        val gymTue = planned(tuesday, WorkoutType.CROSS)
        val result = PlanProgress.compute(listOf(gymMon, gymTue), setOf(tuesday), setOf(wednesday), today = thursday)
        assertEquals(PlanProgress.Status(State.DONE, tuesday), result.status(gymTue))
        assertEquals(PlanProgress.Status(State.DONE_OTHER_DAY, wednesday), result.status(gymMon))
    }

    @Test fun `today's session stays planned until it is done`() {
        val easy = planned(wednesday)
        val result = PlanProgress.compute(listOf(easy), emptySet(), emptySet(), today = wednesday)
        assertEquals(State.PLANNED, result.status(easy)!!.state)
    }

    @Test fun `choices are undone sessions of the right kind within a week, closest first`() {
        val easyMon = planned(monday)
        val longSat = planned(saturday, WorkoutType.LONG)
        val gymWed = planned(wednesday, WorkoutType.CROSS)
        val farAway = planned(monday.plusDays(14))
        val plan = listOf(easyMon, longSat, gymWed, farAway)
        // Monday's run is done; a run on Friday could be Saturday's long run.
        val result = PlanProgress.compute(plan, setOf(monday, friday), emptySet(), today = friday)
        assertEquals(listOf(longSat), PlanProgress.choicesFor(friday, plan, result, cross = false))
        assertEquals(listOf(gymWed), PlanProgress.choicesFor(friday, plan, result, cross = true))
    }

    @Test fun `plans with repeated ids still get a status each`() {
        val plan = listOf(
            PlanWorkoutEntity(date = monday.toString(), type = "EASY", title = "Easy"),
            PlanWorkoutEntity(date = wednesday.toString(), type = "EASY", title = "Easy"),
        )
        val result = PlanProgress.compute(plan, setOf(monday), emptySet(), today = thursday)
        assertEquals(listOf(State.DONE, State.MISSED), result.statuses.map { it.state })
    }
}
