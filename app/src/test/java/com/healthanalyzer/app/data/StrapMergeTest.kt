package com.healthanalyzer.app.data

import com.healthanalyzer.app.samsung.SyncedRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
    @Test fun mergeKeepsWatchReadingBesideStrap() {
        val merged = StrapMerge.merge(run(), listOf(strap(-60_000, 12 * 60)))
        merged.samples.forEach {
            assertEquals(150f, it.hr)
            assertEquals(true, it.hrFromStrap)
            assertEquals(120f, it.watchHr)
        }
    }

    @Test fun strapGapHasNoWatchCopy() {
        val merged = StrapMerge.merge(run(), listOf(strap(60_000, 9 * 60 + 1)))
        val gap = merged.samples.filter { it.t - start < 57_500 }
        gap.forEach {
            assertEquals(120f, it.hr)
            assertNull(it.hrFromStrap)
            assertNull(it.watchHr)
        }
    }

    @Test fun mergingAgainKeepsOriginalWatchReading() {
        val once = StrapMerge.merge(run(), listOf(strap(-60_000, 12 * 60)))
        // A second recording over the same run (e.g. re-imported) must not turn strap readings into "watch" ones.
        val twice = StrapMerge.merge(once, listOf(strap(-60_000, 12 * 60) { 160 }))
        twice.samples.forEach {
            assertEquals(160f, it.hr)
            assertEquals(120f, it.watchHr)
        }
    }

    @Test fun comparisonSummarisesBothDevices() {
        // Strap 150 throughout; watch reads 120 for the first 2 minutes, then 148.
        val samples = (0 until 600 step 5).map { second ->
            Sample(t = start + second * 1000L, hr = 150f, cadence = null, speed = null, power = null,
                hrFromStrap = true, watchHr = if (second < 120) 120f else 148f)
        }
        val comparison = HeartRateComparison.of(samples, start)!!
        assertEquals(120, comparison.pairs)
        assertEquals(150.0, comparison.strapMean, 1e-9)
        assertEquals((24 * 120.0 + 96 * 148.0) / 120, comparison.watchMean, 1e-9)
        assertEquals(148.0, comparison.watchMax, 1e-9)
        // 96 of 120 pairs within 5 bpm.
        assertEquals(0.8, comparison.withinClose, 1e-9)
        assertEquals(60, comparison.bucketSec)
        assertEquals(10, comparison.buckets.size)
        assertEquals(0L, comparison.widestGap!!.startSec)
        val text = comparison.promptText("Polar H10", "the Samsung watch")
        assertTrue(text.contains("Average: strap 150 bpm"))
        assertTrue(text.contains("0:00: 150 / 120"))
    }

    @Test fun comparisonNeedsBothDevices() {
        assertNull(HeartRateComparison.of(watchSamples(tenMinutes), start))
    }

    @Test fun longRunsGetLongerBuckets() {
        val threeHours = (0 until 3 * 3600 step 10).map {
            Sample(t = start + it * 1000L, hr = 140f, cadence = null, speed = null, power = null, hrFromStrap = true, watchHr = 138f)
        }
        val comparison = HeartRateComparison.of(threeHours, start)!!
        assertEquals(120, comparison.bucketSec)
        assertTrue(comparison.buckets.size <= 120)
    }
    @Test fun strapOnlyRunMergedAgainHasNoWatchReading() {
        // No watch samples: the first merge builds them from the strap; a second merge mustn't call them the watch's.
        val once = StrapMerge.merge(run(samples = emptyList()), listOf(strap(0, 601)))
        val twice = StrapMerge.merge(once, listOf(strap(0, 601) { 155 }))
        twice.samples.forEach {
            assertEquals(155f, it.hr)
            assertNull(it.watchHr)
        }
        assertNull(HeartRateComparison.of(twice.samples, start))
    }

    @Test fun watchDropoutStaysMissingOnRemerge() {
        val withDropout = run(samples = watchSamples(tenMinutes).map { if (it.t - start < 60_000) it.copy(hr = null) else it })
        val once = StrapMerge.merge(withDropout, listOf(strap(-60_000, 12 * 60)))
        val twice = StrapMerge.merge(once, listOf(strap(-60_000, 12 * 60) { 160 }))
        twice.samples.filter { it.t - start < 60_000 }.forEach { assertNull(it.watchHr) }
    }

    @Test fun comparisonIgnoresImplausibleReadings() {
        val samples = (0 until 600 step 5).map { second ->
            Sample(t = start + second * 1000L, hr = 150f, cadence = null, speed = null, power = null,
                hrFromStrap = true, watchHr = if (second < 60) 0f else 150f)
        }
        val comparison = HeartRateComparison.of(samples, start)!!
        assertEquals(108, comparison.pairs)
        assertEquals(150.0, comparison.watchMean, 1e-9)
    }

    @Test fun comparisonTimesCountFromRunStart() {
        // Both devices only from minute 3: the first row is 3:00, not 0:00.
        val samples = (180 until 600 step 5).map { second ->
            Sample(t = start + second * 1000L, hr = 150f, cadence = null, speed = null, power = null, hrFromStrap = true, watchHr = 140f)
        }
        val comparison = HeartRateComparison.of(samples, start)!!
        assertEquals(180L, comparison.buckets.first().startSec)
    }

    @Test fun twoHourRunStaysWithinRowLimit() {
        val twoHours = (0..7200 step 10).map {
            Sample(t = start + it * 1000L, hr = 140f, cadence = null, speed = null, power = null, hrFromStrap = true, watchHr = 138f)
        }
        assertTrue(HeartRateComparison.of(twoHours, start)!!.buckets.size <= 120)
    }
    /** A phone copy from [fromMs] after the run's start: 1 s readings of [bpm], 0 where none. */
    private fun phoneCopy(fromMs: Long, seconds: Int, bpm: (Int) -> Int = { 140 }) =
        StrapRecordingEntity.of("ABC123", "Polar H10", start + fromMs, 1, List(seconds) { bpm(it) }, nowMs = 0)
            .copy(id = "ABC123#${start + fromMs}#phone", phoneCopy = true)

    @Test fun strapOwnRecordingWinsOverPhoneCopy() {
        val merged = StrapMerge.merge(run(), listOf(phoneCopy(-60_000, 12 * 60), strap(-60_000, 12 * 60)))
        merged.samples.forEach { assertEquals(150f, it.hr) }
    }

    @Test fun phoneCopyFillsStrapGaps() {
        // The strap lost contact for minutes 3-5; the phone (offset by half a second) has them.
        val own = strap(0, 601) { if (it in 180 until 300) 0 else 150 }
        val phone = StrapRecordingEntity.of("ABC123", "Polar H10", start + 500, 1, List(600) { 140 }, nowMs = 0)
            .copy(id = "phone", phoneCopy = true)
        val merged = StrapMerge.merge(run(), listOf(own, phone))
        assertEquals("Polar H10", merged.run.heartRateSource)
        merged.samples.forEach {
            val second = (it.t - start) / 1000
            val expected = if (second in 182..297) 140f else if (second < 178 || second > 302) 150f else it.hr
            assertEquals(expected, it.hr)
        }
    }

    @Test fun phoneCopyAloneIsUsed() {
        val merged = StrapMerge.merge(run(), listOf(phoneCopy(-60_000, 12 * 60)))
        assertEquals("Polar H10", merged.run.heartRateSource)
        merged.samples.forEach { assertEquals(140f, it.hr) }
    }

    @Test fun phoneCopyFillsOneSecondGapAtHalfSecondOffset() {
        val own = strap(0, 601) { if (it == 300) 0 else 150 }
        val phone = StrapRecordingEntity.of("ABC123", "Polar H10", start + 500, 1, List(600) { 140 }, nowMs = 0)
            .copy(id = "phone", phoneCopy = true)
        val points = StrapMerge.pooledReadings(listOf(own, phone), start, start + 601_000)
        // The phone reading at 299.5 s rounds to the missing second and fills it; 300.5 s belongs to second 301.
        assertEquals(listOf(start + 299_500), points.filter { it.second == 140f }.map { it.first })
    }

    /** Watch log with nothing between [fromSec] and [toSec] after the start (the watch was paused). */
    private fun pausedWatchSamples(fromSec: Int, toSec: Int) =
        watchSamples(tenMinutes).filter { (it.t - start) / 1000 <= fromSec || (it.t - start) / 1000 >= toSec }

    @Test fun strapFillsWatchPause() {
        val original = run(samples = pausedWatchSamples(200, 260))
        val merged = StrapMerge.merge(original, listOf(strap(-60_000, 12 * 60) { 130 }))
        // Readings more than 2.5 s from the watch samples at 200 s and 260 s: 203..257 s.
        val fill = merged.samples.filter { it.t - start in 200_001 until 260_000 }
        assertEquals((203..257).map { start + it * 1000L }, fill.map { it.t })
        fill.forEach {
            assertEquals(130f, it.hr)
            assertEquals(true, it.hrFromStrap)
            assertEquals(true, it.strapOnly)
            assertNull(it.watchHr)
            assertNull(it.speed)
            assertNull(it.cadence)
        }
        assertEquals(original.samples.size + 55, merged.samples.size)
        assertEquals(merged.samples.size, merged.run.sampleCount)
        assertEquals(merged.samples.sortedBy { it.t }, merged.samples)
    }

    @Test fun shortWatchGapIsNotFilled() {
        // 10 s between watch samples is not a pause.
        val original = run(samples = pausedWatchSamples(200, 210))
        val merged = StrapMerge.merge(original, listOf(strap(-60_000, 12 * 60)))
        assertEquals(original.samples.size, merged.samples.size)
    }

    @Test fun pauseFillIsStableOnRemerge() {
        val once = StrapMerge.merge(run(samples = pausedWatchSamples(200, 260)), listOf(strap(-60_000, 12 * 60) { 130 }))
        val twice = StrapMerge.merge(once, listOf(strap(-60_000, 12 * 60) { 135 }))
        assertEquals(once.samples.map { it.t }, twice.samples.map { it.t })
        twice.samples.filter { it.t - start in 200_001 until 260_000 }.forEach {
            assertEquals(135f, it.hr)
            assertNull(it.watchHr)
        }
    }

    @Test fun pauseFillWithoutStrapReadingIsDroppedOnRemerge() {
        val once = StrapMerge.merge(run(samples = pausedWatchSamples(200, 260)), listOf(strap(-60_000, 12 * 60)))
        // A later recording that lost contact through the pause.
        val lostContact = strap(-60_000, 12 * 60) { if (it - 60 in 200..260) 0 else 150 }
        val twice = StrapMerge.merge(once, listOf(lostContact))
        assertEquals("Polar H10", twice.run.heartRateSource)
        assertTrue(twice.samples.none { it.t - start in 200_001 until 260_000 })
        assertEquals(twice.samples.size, twice.run.sampleCount)
    }

    @Test fun strapFillsWhereWatchStartsLate() {
        // Watch log starts 30 s after the run's start.
        val original = run(samples = watchSamples(tenMinutes).filter { it.t - start >= 30_000 })
        val merged = StrapMerge.merge(original, listOf(strap(0, 601)))
        // From the run's own start (no margin there) up to 2.5 s before the first watch sample.
        assertEquals((0..27).map { start + it * 1000L }, merged.samples.filter { it.t - start < 30_000 }.map { it.t })
    }

    @Test fun fiveSecondStrapFillsPauseUpToItsEdges() {
        val recording = StrapRecordingEntity.of("ABC123", "Polar H10", start, 5, List(121) { 130 }, nowMs = 0)
        val merged = StrapMerge.merge(run(samples = pausedWatchSamples(200, 260)), listOf(recording))
        // 2.5 s margin at the watch samples, as for a 1 s strap: 205..255 s.
        assertEquals((205..255 step 5).map { start + it * 1000L }, merged.samples.filter { it.t - start in 200_001 until 260_000 }.map { it.t })
    }

    @Test fun mergeOrderDoesNotChangePauseFill() {
        val phone = strap(-60_000, 12 * 60) { 140 }.let { it.copy(id = "${it.id}#phone", phoneCopy = true) }
        val own = StrapRecordingEntity.of("ABC123", "Polar H10", start - 60_000, 5, List(145) { 150 }, nowMs = 0)
        val paused = run(samples = pausedWatchSamples(200, 260))
        val phoneFirst = StrapMerge.merge(StrapMerge.merge(paused, listOf(phone)), listOf(phone, own))
        val together = StrapMerge.merge(paused, listOf(phone, own))
        assertEquals(together.samples, phoneFirst.samples)
    }

    @Test fun phoneGapInPauseIsFilledOnceStrapArrives() {
        // The phone lost the strap from 230 to 240 s, inside the pause; the strap's own recording has it.
        val phone = strap(-60_000, 12 * 60) { if (it - 60 in 230..240) 0 else 140 }.let { it.copy(id = "${it.id}#phone", phoneCopy = true) }
        val own = strap(-60_000, 12 * 60) { 150 }
        val paused = run(samples = pausedWatchSamples(200, 260))
        val merged = StrapMerge.merge(StrapMerge.merge(paused, listOf(phone)), listOf(phone, own))
        assertEquals((203..257).map { start + it * 1000L }, merged.samples.filter { it.t - start in 200_001 until 260_000 }.map { it.t })
    }

    @Test fun watchRowWithoutValuesSurvivesRemerge() {
        // Watch rows every 10 s, one at 200 s carrying nothing (e.g. a GPS-only record): not a pause to fill.
        val watch = (0..600 step 10).map {
            if (it == 200) Sample(t = start + it * 1000L, hr = null, cadence = null, speed = null, power = null)
            else Sample(t = start + it * 1000L, hr = 120f, cadence = 170f, speed = 3.3f, power = null)
        }
        val once = StrapMerge.merge(run(samples = watch), listOf(strap(-60_000, 12 * 60)))
        val twice = StrapMerge.merge(once, listOf(strap(-60_000, 12 * 60)))
        assertEquals(once.samples, twice.samples)
        assertTrue(twice.samples.none { it.strapOnly == true })
        assertEquals(150f, twice.samples.single { it.t == start + 200_000 }.hr)
    }

    @Test fun runWithoutSamplesMergedInEitherOrderMatches() {
        // Phone copy lost the strap from 200 to 230 s; the strap's own recording has every second.
        val phone = strap(0, 601) { if (it in 200..230) 0 else 140 }.let { it.copy(id = "${it.id}#phone", phoneCopy = true) }
        val own = strap(0, 601) { 150 }
        val noSamples = run(samples = emptyList())
        val phoneFirst = StrapMerge.merge(StrapMerge.merge(noSamples, listOf(phone)), listOf(phone, own))
        assertEquals(StrapMerge.merge(noSamples, listOf(phone, own)).samples, phoneFirst.samples)
        assertEquals(601, phoneFirst.samples.size)
    }
}
