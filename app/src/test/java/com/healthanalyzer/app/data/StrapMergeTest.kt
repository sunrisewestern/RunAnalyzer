package com.healthanalyzer.app.data

import com.healthanalyzer.app.samsung.SyncedRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StrapMergeTest {
    private val start = 1_765_000_000_000L
    private val tenMinutes = 10 * 60_000L

    private fun run(durationMs: Long = tenMinutes, samples: List<Sample> = watchSamples(durationMs)) = SyncedRun(
        run = RunEntity(
            id = "run", dataPointUid = "u", exerciseType = "RUNNING",
            startEpochMs = start, endEpochMs = start + durationMs, zoneOffsetSec = 0, title = null,
            durationSec = durationMs / 1000, distanceM = 2000f, calories = 100f,
            meanHeartRate = 120f, maxHeartRate = 130f, minHeartRate = 110f,
            meanSpeed = 3.3f, maxSpeed = null, meanCadence = 170f, maxCadence = null, altitudeGain = null,
            altitudeLoss = null, maxAltitude = null, minAltitude = null, meanPower = null, maxPower = null,
            vo2Max = null, stepCount = null, sampleCount = samples.size, routePointCount = 0,
            sourceAppId = null, sourceDeviceId = null, updatedEpochMs = null,
        ),
        samples = samples,
        route = emptyList(),
    )

    /** Watch log: one sample every 5 s, wrist HR 120, cadence 170. */
    private fun watchSamples(durationMs: Long) = (0..durationMs step 5_000L).map {
        Sample(t = start + it, hr = 120f, cadence = 170f, speed = 3.3f, power = null)
    }

    /** Strap recording from [fromMs] after the run's start, 1 s readings of [bpm]. */
    private fun strap(fromMs: Long, seconds: Int, bpm: (Int) -> Int = { 150 }) =
        StrapRecordingEntity.of("ABC123", "Polar H10", start + fromMs, 1, List(seconds) { bpm(it) }, nowMs = 0)

    @Test fun coveringStrapReplacesHeartRateOnly() {
        val original = run()
        val merged = StrapMerge.merge(original, listOf(strap(-60_000, 12 * 60) { 140 + it % 21 }))

        assertEquals("Polar H10", merged.run.heartRateSource)
        assertEquals(160f, merged.run.maxHeartRate)
        assertEquals(140f, merged.run.minHeartRate)
        // Everything else stays from the watch.
        assertEquals(original.run.distanceM, merged.run.distanceM)
        assertEquals(original.samples.size, merged.samples.size)
        assertEquals(original.samples.map { it.cadence }, merged.samples.map { it.cadence })
        merged.samples.forEach { assertEquals(140f + ((it.t - start + 60_000) / 1000 % 21), it.hr) }
    }

    @Test fun partialCoverageKeepsWatchHeartRate() {
        val original = run()
        // Strap ran for only 5 of the 10 minutes.
        assertSame(original, StrapMerge.merge(original, listOf(strap(0, 5 * 60))))
    }

    @Test fun recordingElsewhereIsIgnored() {
        val original = run()
        assertSame(original, StrapMerge.merge(original, listOf(strap(tenMinutes + 60_000, 600))))
    }

    @Test fun dropoutsDoNotCount() {
        val original = run()
        // Contact lost (0 bpm) for the second half.
        val recording = strap(0, 600) { if (it < 300) 150 else 0 }
        assertSame(original, StrapMerge.merge(original, listOf(recording)))
    }

    @Test fun runWithoutSamplesGetsStrapSamples() {
        val merged = StrapMerge.merge(run(samples = emptyList()), listOf(strap(0, 601)))
        assertEquals(601, merged.samples.size)
        assertEquals(150f, merged.samples.first().hr)
        assertEquals(150f, merged.run.meanHeartRate)
    }

    @Test fun strapGapKeepsWatchReading() {
        // Strap starts 1 minute late: 90% coverage, so it is used, but the first minute stays from the watch.
        val merged = StrapMerge.merge(run(), listOf(strap(60_000, 9 * 60 + 1)))
        assertEquals("Polar H10", merged.run.heartRateSource)
        merged.samples.forEach { assertEquals(if (it.t - start < 57_500) 120f else 150f, it.hr) }
    }

    @Test fun mixedIntervalsCountAsCovered() {
        val firstHalf = strap(0, 300)
        val secondHalf = StrapRecordingEntity.of("ABC123", "Polar H10", start + 300_000, 5, List(61) { 160 }, nowMs = 0)
        val merged = StrapMerge.merge(run(), listOf(firstHalf, secondHalf))
        assertEquals("Polar H10", merged.run.heartRateSource)
        assertEquals(160f, merged.run.maxHeartRate)
    }

    @Test fun sampleCountFollowsSamples() {
        val merged = StrapMerge.merge(run(samples = emptyList()), listOf(strap(0, 601)))
        assertEquals(merged.samples.size, merged.run.sampleCount)
    }

    @Test fun nearestReadingWithinTolerance() {
        val points = listOf(1_000L to 100f, 2_000L to 110f, 10_000L to 150f)
        assertEquals(110f, StrapMerge.nearest(points, 2_400L, 2_500L))
        assertEquals(150f, StrapMerge.nearest(points, 9_000L, 2_500L))
        assertNull(StrapMerge.nearest(points, 6_000L, 2_500L))
    }

    @Test fun recordingEndFollowsReadingCount() {
        val recording = strap(0, 90)
        assertEquals(start + 90_000L, recording.endEpochMs)
        assertEquals(90, recording.readings().size)
    }
}
