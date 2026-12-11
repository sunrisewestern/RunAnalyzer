package com.healthanalyzer.app.data

import com.healthanalyzer.app.ai.PlanWorkoutEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class WeeklyProgressTest {
    /** A Thursday; its week starts Monday 2026-12-07. */
    private val today = LocalDate.of(2026, 12, 10)

    private fun run(
        id: String,
        start: LocalDateTime,
        km: Double,
        minutes: Long,
        hr: Float? = null,
        offsetSec: Int = 0,
    ) = RunEntity(
        id = id, dataPointUid = id, exerciseType = "RUNNING",
        startEpochMs = start.toInstant(ZoneOffset.ofTotalSeconds(offsetSec)).toEpochMilli(),
        endEpochMs = start.plusMinutes(minutes).toInstant(ZoneOffset.ofTotalSeconds(offsetSec)).toEpochMilli(),
        zoneOffsetSec = offsetSec, title = null, durationSec = minutes * 60, distanceM = (km * 1000).toFloat(),
        calories = 0f, meanHeartRate = hr, maxHeartRate = null, minHeartRate = null, meanSpeed = null,
        maxSpeed = null, meanCadence = null, maxCadence = null, altitudeGain = null, altitudeLoss = null,
        maxAltitude = null, minAltitude = null, meanPower = null, maxPower = null, vo2Max = null,
        stepCount = null, sampleCount = 0, routePointCount = 0, sourceAppId = null, sourceDeviceId = null,
        updatedEpochMs = null,
    )

    private fun planned(date: String, km: Float?) =
        PlanWorkoutEntity(date = date, type = "EASY", title = "Easy", distanceKm = km)

    @Test
    fun coversPastWeeksEndingThisWeekWithEmptyWeeksAtZero() {
        val weeks = WeeklyProgress.build(emptyList(), emptyList(), today, pastWeeks = 4)

        assertEquals(
            listOf("2026-11-16", "2026-11-23", "2026-11-30", "2026-12-07"),
            weeks.map { it.weekStart.toString() },
        )
        weeks.forEach { week ->
            assertEquals(0, week.runs)
            assertEquals(0.0, week.distanceKm, 1e-9)
            assertEquals(0L, week.durationSec)
            assertNull(week.avgPaceSecPerKm)
            assertNull(week.avgHeartRate)
            assertNull(week.plannedKm)
        }
    }

    @Test
    fun bucketsRunsByLocalDateIntoMondayWeeks() {
        val runs = listOf(
            // Monday 00:05 and Sunday 23:50 of the same week.
            run("mon", LocalDateTime.of(2026, 11, 30, 0, 5), km = 5.0, minutes = 30),
            run("sun", LocalDateTime.of(2026, 12, 6, 23, 50), km = 10.0, minutes = 60),
            // Sunday 23:30 in UTC is already Monday 00:30 where it was run (UTC+1): next week.
            run("tz", LocalDateTime.of(2026, 12, 7, 0, 30), km = 4.0, minutes = 24, offsetSec = 3600),
            // Older than the window: left out.
            run("old", LocalDateTime.of(2026, 10, 1, 8, 0), km = 20.0, minutes = 120),
        )
        val weeks = WeeklyProgress.build(runs, emptyList(), today, pastWeeks = 3).associateBy { it.weekStart.toString() }

        assertEquals(setOf("2026-11-23", "2026-11-30", "2026-12-07"), weeks.keys)
        assertEquals(0, weeks.getValue("2026-11-23").runs)
        weeks.getValue("2026-11-30").let { week ->
            assertEquals(2, week.runs)
            assertEquals(15.0, week.distanceKm, 1e-6)
            assertEquals(90 * 60L, week.durationSec)
            assertEquals(360.0, week.avgPaceSecPerKm!!, 1e-6)
        }
        weeks.getValue("2026-12-07").let { week ->
            assertEquals(1, week.runs)
            assertEquals(4.0, week.distanceKm, 1e-6)
        }
    }

    @Test
    fun heartRateIsTimeWeighted() {
        val runs = listOf(
            run("a", LocalDateTime.of(2026, 12, 8, 7, 0), km = 5.0, minutes = 30, hr = 140f),
            run("b", LocalDateTime.of(2026, 12, 9, 7, 0), km = 10.0, minutes = 60, hr = 155f),
            run("c", LocalDateTime.of(2026, 12, 10, 7, 0), km = 2.0, minutes = 10, hr = null),
        )
        val week = WeeklyProgress.build(runs, emptyList(), today, pastWeeks = 1).single()

        assertEquals(3, week.runs)
        assertEquals((140.0 * 30 + 155.0 * 60) / 90, week.avgHeartRate!!, 1e-6)
    }

    @Test
    fun plannedKmPerWeekAndUpcomingPlanWeeks() {
        val workouts = listOf(
            planned("2026-12-08", 6f),
            planned("2026-12-13", 12f),
            // Next week holds only a session without distance.
            planned("2026-12-16", null),
            planned("2026-12-22", 8f),
        )
        val weeks = WeeklyProgress.build(emptyList(), workouts, today, pastWeeks = 2)

        assertEquals(listOf("2026-11-30", "2026-12-07", "2026-12-14", "2026-12-21"), weeks.map { it.weekStart.toString() })
        assertNull(weeks[0].plannedKm)
        assertEquals(18.0, weeks[1].plannedKm!!, 1e-6)
        assertEquals(0.0, weeks[2].plannedKm!!, 1e-6)
        assertEquals(8.0, weeks[3].plannedKm!!, 1e-6)
        assertEquals(0.0, weeks[3].distanceKm, 1e-9)
    }

    @Test
    fun upcomingWeeksAreCapped() {
        val workouts = listOf(planned("2027-06-01", 10f))
        val weeks = WeeklyProgress.build(emptyList(), workouts, today, pastWeeks = 1, maxFutureWeeks = 2)

        assertEquals(listOf("2026-12-07", "2026-12-14", "2026-12-21"), weeks.map { it.weekStart.toString() })
        weeks.forEach { assertNull(it.plannedKm) }
    }
}
