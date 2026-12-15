package com.healthanalyzer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunBreakdownTest {

    /** 1 Hz rows at 2.5 m/s: [firstSec] s of running, a [pauseSec] s pause, then [secondSec] s more. */
    private fun samples(firstSec: Int, pauseSec: Int, secondSec: Int): List<Sample> {
        val out = mutableListOf<Sample>()
        fun run(from: Int, n: Int, hr: Float) = (0..n).forEach { i ->
            val t = (from + i) * 1000L
            out += Sample(t = t, hr = hr, cadence = null, speed = null, power = null)
            out += Sample(t = t + 400, hr = null, cadence = 170f, speed = 2.5f, power = null)
        }
        run(0, firstSec, 150f)
        run(firstSec + pauseSec, secondSec, 120f)
        return out
    }

    @Test fun pauseIsLeftOutOfSplitTimeAndListed() {
        val b = RunAnalysis.breakdown(samples(firstSec = 200, pauseSec = 60, secondSec = 400))
        assertEquals(2, b.splits.size)
        val first = b.splits[0]
        assertEquals(1000.0, first.distanceM, 3.0)
        assertEquals(400.0, first.durationSec, 2.0)
        assertEquals(400.0, first.paceSecPerKm, 2.0)
        assertEquals(60.0, first.pausedSec, 0.01)
        assertEquals(150f, first.maxHeartRate!!, 0f)
        assertEquals(0.88, first.stepLengthM!!, 0.01)
        assertEquals(0.0, b.splits[1].pausedSec, 0.0)

        val pause = b.pauses.single()
        assertEquals(500.0, pause.atDistanceM, 3.0)
        assertEquals(60.0, pause.durationSec, 0.01)
        assertEquals(150f, pause.hrBefore!!, 0f)
        assertEquals(120f, pause.hrAfter!!, 0f)
    }

    @Test fun elevationIsSplitPerKmAndIgnoresJitter() {
        val s = samples(firstSec = 400, pauseSec = 0, secondSec = 400)
        // Climb 20 m over the first km with ±0.1 m jitter, then drop 8 m over the second.
        val route = (0..800).map { i ->
            val alt = if (i <= 400) 100 + i * 0.05 else 120 - (i - 400) * 0.02
            RoutePoint(t = i * 1000L + 400, lat = 0f, lon = 0f, alt = (alt + if (i % 2 == 0) 0.1 else -0.1).toFloat(), acc = 3f)
        }
        val splits = RunAnalysis.breakdown(s, route).splits
        assertEquals(20.0, splits[0].elevationGainM!!, 1.0)
        assertEquals(0.0, splits[0].elevationLossM!!, 0.6)
        assertEquals(0.0, splits[1].elevationGainM!!, 0.6)
        assertEquals(8.0, splits[1].elevationLossM!!, 1.0)
    }

    @Test fun noAltitudeMeansNoElevation() {
        assertNull(RunAnalysis.breakdown(samples(400, 0, 10)).splits.first().elevationGainM)
    }

    @Test fun halvesUseMovingTimeOnly() {
        val (a, b) = RunAnalysis.halves(samples(firstSec = 300, pauseSec = 600, secondSec = 300))!!
        assertEquals(400.0, a.paceSecPerKm, 1.0)
        assertEquals(400.0, b.paceSecPerKm, 1.0)
        assertEquals(150.0, a.meanHeartRate, 0.5)
        assertEquals(120.0, b.meanHeartRate, 0.5)
    }

    @Test fun strapReadingsDuringPauseStayOutOfSplits() {
        val watch = samples(firstSec = 200, pauseSec = 60, secondSec = 400)
        // The strap kept recording through the pause, at a resting 100 bpm.
        val fill = (203..257).map { Sample(t = it * 1000L, hr = 100f, cadence = null, speed = null, power = null, hrFromStrap = true, strapOnly = true) }
        val plain = RunAnalysis.breakdown(watch)
        val filled = RunAnalysis.breakdown((watch + fill).sortedBy { it.t })
        assertEquals(plain.splits.map { it.meanHeartRate }, filled.splits.map { it.meanHeartRate })
        assertEquals(plain.splits.map { it.maxHeartRate }, filled.splits.map { it.maxHeartRate })
        assertEquals(plain.pauses, filled.pauses)
    }

    private fun strapOnly(fromSec: Int, toSec: Int, bpm: Float) =
        (fromSec..toSec).map { Sample(t = it * 1000L, hr = bpm, cadence = null, speed = null, power = null, hrFromStrap = true, strapOnly = true) }

    @Test fun strapReadingsBeforeStartAndAfterStopStayOutOfSplits() {
        val watch = samples(firstSec = 400, pauseSec = 0, secondSec = 400).map { it.copy(t = it.t + 60_000) }
        // Standing for a minute before the watch logged anything, and three minutes after it stopped.
        val filled = (watch + strapOnly(0, 57, 90f) + strapOnly(864, 1040, 100f)).sortedBy { it.t }
        val plain = RunAnalysis.breakdown(watch)
        assertEquals(plain.splits.map { it.meanHeartRate }, RunAnalysis.breakdown(filled).splits.map { it.meanHeartRate })
    }

    @Test fun pauseHeartRateAfterIsFromTheRestart() {
        // 60 s pause after 200 s; the strap read 152 until 210 s, then lost contact.
        val watch = samples(firstSec = 200, pauseSec = 60, secondSec = 400)
            .filterNot { it.t == 260_000L } // the restart's speed row comes before its heart rate
        val restartHr = Sample(t = 260_800, hr = 105f, cadence = null, speed = null, power = null)
        val filled = (watch + strapOnly(203, 210, 152f) + restartHr).sortedBy { it.t }
        assertEquals(105f, RunAnalysis.breakdown(filled).pauses.single().hrAfter!!, 0f)
    }

    @Test fun halvesLeaveStrapPauseReadingsOut() {
        val watch = samples(firstSec = 300, pauseSec = 600, secondSec = 300)
        val filled = (watch + strapOnly(303, 897, 90f)).sortedBy { it.t }
        val (a, b) = RunAnalysis.halves(filled)!!
        assertEquals(150.0, a.meanHeartRate, 0.5)
        assertEquals(120.0, b.meanHeartRate, 0.5)
    }
}
