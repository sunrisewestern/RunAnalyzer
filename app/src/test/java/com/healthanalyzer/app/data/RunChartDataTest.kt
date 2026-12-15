package com.healthanalyzer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunChartDataTest {
    private val start = 1_765_000_000_000L

    private fun run(durationSec: Long) = RunEntity(
        id = "run", dataPointUid = "u", exerciseType = "RUNNING",
        startEpochMs = start, endEpochMs = start + durationSec * 1000, zoneOffsetSec = 0, title = null,
        durationSec = durationSec, distanceM = 2000f, calories = 100f,
        meanHeartRate = 150f, maxHeartRate = 170f, minHeartRate = 110f,
        meanSpeed = 3.3f, maxSpeed = null, meanCadence = 170f, maxCadence = null, altitudeGain = null,
        altitudeLoss = null, maxAltitude = null, minAltitude = null, meanPower = null, maxPower = null,
        vo2Max = null, stepCount = null, sampleCount = 0, routePointCount = 0,
        sourceAppId = null, sourceDeviceId = null, updatedEpochMs = null,
    )

    private fun samples(seconds: IntProgression, speed: Float? = 3.33f, hr: Float? = 150f) = seconds.map {
        Sample(t = start + it * 1000L, hr = hr, cadence = 170f, speed = speed, power = null)
    }

    @Test fun paceComesFromSpeed() {
        val data = RunChartData.build(run(600), samples(0..600 step 5, speed = 4f), emptyList())
        // 4 m/s is 250 s/km.
        data.points(RunSeries.PACE).forEach { assertEquals(250.0, it.value, 1e-6) }
    }

    @Test fun standingStillBreaksThePaceLine() {
        val moving = samples(0..300 step 5) + samples(305..400 step 5, speed = 0f) + samples(405..600 step 5)
        val data = RunChartData.build(run(600), moving, emptyList())
        assertEquals(2, data.series.getValue(RunSeries.PACE).size)
        // Heart rate carried on, so its line doesn't break.
        assertEquals(1, data.series.getValue(RunSeries.HEART_RATE).size)
    }

    @Test fun longRunsAreAveragedDown() {
        val data = RunChartData.build(run(4 * 3600), samples(0..4 * 3600), emptyList())
        assertTrue(data.points(RunSeries.HEART_RATE).size <= RunChartData.MAX_POINTS + 1)
    }

    @Test fun watchHrOnlyForStrapReplacedReadings() {
        val plain = RunChartData.build(run(600), samples(0..600 step 5), emptyList())
        assertFalse(RunSeries.WATCH_HR in plain.series)
        val merged = samples(0..600 step 5).map { it.copy(hrFromStrap = true, watchHr = 140f) }
        val data = RunChartData.build(run(600), merged, emptyList())
        data.points(RunSeries.WATCH_HR).forEach { assertEquals(140.0, it.value, 1e-6) }
    }

    @Test fun implausibleHeartRateIsLeftOut() {
        val data = RunChartData.build(run(600), samples(0..600 step 5, hr = 0f), emptyList())
        assertFalse(RunSeries.HEART_RATE in data.series)
    }

    @Test fun elevationComesFromTheRoute() {
        val route = (0..600 step 10).map { RoutePoint(t = start + it * 1000L, lat = 43f, lon = -79f, alt = 80f + it / 60f, acc = null) }
        val data = RunChartData.build(run(600), emptyList(), route)
        assertEquals(listOf(RunSeries.ELEVATION), data.available)
        assertEquals(80.0, data.points(RunSeries.ELEVATION).first().value, 0.5)
    }

    @Test fun valueAtFindsNearbyPointsOnly() {
        val data = RunChartData.build(run(600), samples(0..300 step 5), emptyList())
        assertEquals(150.0, data.valueAt(RunSeries.HEART_RATE, 120.0)!!, 1e-6)
        assertNull(data.valueAt(RunSeries.HEART_RATE, 550.0))
    }

    @Test fun watchHrCarriesOnWhereStrapDroppedOut() {
        // Strap lost contact from 200 to 300 s: those samples hold the watch's own reading.
        val merged = samples(0..600 step 5).map {
            if ((it.t - start) / 1000 in 200..300) it.copy(hr = 140f) else it.copy(hrFromStrap = true, watchHr = 140f)
        }
        val data = RunChartData.build(run(600), merged, emptyList())
        assertEquals(1, data.series.getValue(RunSeries.WATCH_HR).size)
        assertEquals(140.0, data.valueAt(RunSeries.WATCH_HR, 250.0)!!, 1e-6)
    }

    @Test fun strapPauseFillKeepsHeartRateLineUnbroken() {
        // Watch paused from 200 to 320 s; the strap kept recording (as StrapMerge fills it).
        val watch = (samples(0..200 step 5) + samples(320..600 step 5)).map { it.copy(hrFromStrap = true, watchHr = 140f) }
        val fill = (203..317).map {
            Sample(t = start + it * 1000L, hr = 110f, cadence = null, speed = null, power = null, hrFromStrap = true, strapOnly = true)
        }
        val data = RunChartData.build(run(600), (watch + fill).sortedBy { it.t }, emptyList())
        assertEquals(1, data.series.getValue(RunSeries.HEART_RATE).size)
        assertEquals(110.0, data.valueAt(RunSeries.HEART_RATE, 260.0)!!, 1e-6)
        // Pace and the watch's line still break: neither had anything while paused.
        assertEquals(2, data.series.getValue(RunSeries.PACE).size)
        assertEquals(2, data.series.getValue(RunSeries.WATCH_HR).size)
    }
}
