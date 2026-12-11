package com.healthanalyzer.app.data

import com.healthanalyzer.app.ai.PlanWorkoutEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** One Monday-to-Sunday week of running, with the plan's distance for it when there is one. */
data class WeekTotals(
    /** The week's Monday. */
    val weekStart: LocalDate,
    val runs: Int,
    val distanceKm: Double,
    val durationSec: Long,
    /** Time over distance of the week's runs; null without distance. */
    val avgPaceSecPerKm: Double?,
    /** Time-weighted mean of the runs' average heart rate; null when none has one. */
    val avgHeartRate: Double?,
    /** Planned km this week; null when the plan has no workout in it. */
    val plannedKm: Double?,
)

/** Weekly totals for the progression chart. Pure Kotlin, no Android. */
object WeeklyProgress {
    /**
     * The [pastWeeks] weeks up to and including the current one, then the weeks after it that the
     * plan still covers (at most [maxFutureWeeks]). Weeks start on Monday, runs are placed by
     * their local start date, and a week without runs has zero totals.
     */
    fun build(
        runs: List<RunEntity>,
        workouts: List<PlanWorkoutEntity>,
        today: LocalDate,
        pastWeeks: Int = 12,
        maxFutureWeeks: Int = 8,
    ): List<WeekTotals> {
        val thisWeek = monday(today)
        val firstWeek = thisWeek.minusWeeks((pastWeeks - 1).toLong().coerceAtLeast(0))
        val lastPlanned = workouts.mapNotNull { it.localDate }.maxOrNull()?.let(::monday)
        val lastWeek = listOfNotNull(thisWeek, lastPlanned?.coerceAtMost(thisWeek.plusWeeks(maxFutureWeeks.toLong()))).max()

        val runsByWeek = runs.groupBy { monday(localDate(it)) }
        val plannedByWeek = workouts.groupBy { workout -> workout.localDate?.let(::monday) }

        return generateSequence(firstWeek) { it.plusWeeks(1) }
            .takeWhile { !it.isAfter(lastWeek) }
            .map { week ->
                val weekRuns = runsByWeek[week].orEmpty()
                val km = weekRuns.sumOf { (it.distanceM ?: 0f) / 1000.0 }
                val time = weekRuns.sumOf { it.durationSec }
                val distanceTime = weekRuns.filter { (it.distanceM ?: 0f) > 0f }.sumOf { it.durationSec }
                val hrRuns = weekRuns.filter { (it.meanHeartRate ?: 0f) > 0f && it.durationSec > 0 }
                val hrTime = hrRuns.sumOf { it.durationSec }
                WeekTotals(
                    weekStart = week,
                    runs = weekRuns.size,
                    distanceKm = km,
                    durationSec = time,
                    avgPaceSecPerKm = if (km > 0) distanceTime / km else null,
                    avgHeartRate = if (hrTime > 0) hrRuns.sumOf { it.meanHeartRate!!.toDouble() * it.durationSec } / hrTime else null,
                    plannedKm = plannedByWeek[week]?.sumOf { (it.distanceKm ?: 0f).toDouble() },
                )
            }
            .toList()
    }

    fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
}
