package com.healthanalyzer.app.ai

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Which planned workouts were done, and on which day. The plan is a guide, not a timetable:
 *
 * - A run on the planned day counts for it.
 * - A run on a day with no run planned counts for the closest earlier planned run of the same
 *   Monday–Sunday week that is still undone: the session was moved to a later day.
 * - Cross training is done by a logged other workout (strength, hike, ride) the same way, on its
 *   day or later in the week. A run on a cross-training day that didn't stand in for an earlier
 *   run counts for it too.
 *
 * Running a session earlier than planned isn't guessed (an extra run would mark the rest of the
 * week done); the Plan screen offers to move the planned workout to that day instead.
 */
object PlanProgress {

    enum class State { DONE, DONE_OTHER_DAY, MISSED, PLANNED }

    /** [doneOn] is the day it was done: the planned day for [State.DONE], another day for [State.DONE_OTHER_DAY]. */
    data class Status(val state: State, val doneOn: LocalDate? = null) {
        val done: Boolean get() = state == State.DONE || state == State.DONE_OTHER_DAY
    }

    /**
     * [statuses] is aligned with the plan list given to [compute] (ids may repeat in tests);
     * [countedFor] lists, per recorded day, the planned workouts of other days it counted for.
     */
    class Result(
        private val plan: List<PlanWorkoutEntity>,
        val statuses: List<Status>,
        val countedFor: Map<LocalDate, List<PlanWorkoutEntity>>,
    ) {
        /** By database id, for the screen (stored workouts have distinct ids). */
        val byId: Map<Long, Status> by lazy { plan.indices.associate { plan[it].id to statuses[it] } }

        fun status(workout: PlanWorkoutEntity): Status? = byId[workout.id]
    }

    /**
     * [runDays] are days with a run recorded, [otherDays] days with a logged other workout.
     * A workout on [today] or later that isn't done yet is [State.PLANNED]; earlier ones are [State.MISSED].
     */
    fun compute(
        plan: List<PlanWorkoutEntity>,
        runDays: Set<LocalDate>,
        otherDays: Set<LocalDate>,
        today: LocalDate,
    ): Result {
        val dates = plan.map { it.localDate }
        val statuses = arrayOfNulls<Status>(plan.size)
        val countedFor = mutableMapOf<LocalDate, MutableList<PlanWorkoutEntity>>()

        // ---- same day ---- //
        plan.forEachIndexed { i, workout ->
            val date = dates[i] ?: return@forEachIndexed
            val recorded = if (workout.workoutType == WorkoutType.CROSS) otherDays else runDays
            if (date in recorded) statuses[i] = Status(State.DONE, date)
        }

        // ---- moved to a later day of the week ---- //
        fun moveForward(recordedDays: Set<LocalDate>, cross: Boolean) {
            val plannedDays = plan.indices.filter { (plan[it].workoutType == WorkoutType.CROSS) == cross }.mapNotNull { dates[it] }.toSet()
            recordedDays.filter { it !in plannedDays }.sorted().forEach { day ->
                val match = plan.indices
                    .filter { i ->
                        val date = dates[i]
                        statuses[i] == null && date != null && date < day && monday(date) == monday(day) &&
                            (plan[i].workoutType == WorkoutType.CROSS) == cross
                    }
                    // The closest earlier day; the first listed on that day.
                    .sortedWith(compareByDescending<Int> { dates[it] }.thenBy { it })
                    .firstOrNull() ?: return@forEach
                statuses[match] = Status(State.DONE_OTHER_DAY, day)
                countedFor.getOrPut(day) { mutableListOf() } += plan[match]
            }
        }
        moveForward(runDays, cross = false)

        // ---- a run on a cross-training day ---- //
        // Only a run that neither had its own planned run nor stood in for an earlier one.
        val runPlannedDays = plan.indices.filter { plan[it].workoutType != WorkoutType.CROSS }.mapNotNull { dates[it] }.toSet()
        plan.indices.forEach { i ->
            val date = dates[i] ?: return@forEach
            if (statuses[i] == null && plan[i].workoutType == WorkoutType.CROSS && date in runDays && date !in runPlannedDays &&
                countedFor[date].orEmpty().none { it.workoutType != WorkoutType.CROSS }
            ) statuses[i] = Status(State.DONE, date)
        }

        moveForward(otherDays, cross = true)

        // ---- the rest ---- //
        val result = plan.indices.map { i ->
            statuses[i] ?: Status(if (dates[i]?.isBefore(today) == true) State.MISSED else State.PLANNED)
        }
        return Result(plan, result, countedFor)
    }

    /**
     * Planned workouts a recording on [day] could stand for: not done yet, of the right kind
     * ([cross] = cross training), within a week either side; the closest first.
     */
    fun choicesFor(
        day: LocalDate,
        plan: List<PlanWorkoutEntity>,
        result: Result,
        cross: Boolean,
    ): List<PlanWorkoutEntity> = plan.indices
        .filter { i ->
            val date = plan[i].localDate
            date != null && date != day && !result.statuses[i].done &&
                (plan[i].workoutType == WorkoutType.CROSS) == cross &&
                kotlin.math.abs(date.toEpochDay() - day.toEpochDay()) <= 7
        }
        .sortedWith(compareBy({ kotlin.math.abs(plan[it].localDate!!.toEpochDay() - day.toEpochDay()) }, { plan[it].date }))
        .map { plan[it] }

    private fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
}
