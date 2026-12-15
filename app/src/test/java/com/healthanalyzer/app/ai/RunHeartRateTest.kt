package com.healthanalyzer.app.ai

import com.healthanalyzer.app.data.RunEntity
import com.healthanalyzer.app.data.SOURCE_GARMIN_FIT
import com.healthanalyzer.app.data.SOURCE_HEALTH_CONNECT
import com.healthanalyzer.app.data.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunHeartRateTest {

    private val start = 1_765_000_000_000L

    private fun run(heartRateSource: String? = null, source: String? = null, sourceAppId: String? = null, distanceM: Float? = 1000f) =
        RunEntity(
            id = "r1", dataPointUid = "u", exerciseType = "RUNNING", startEpochMs = start, endEpochMs = start + 600_000,
            zoneOffsetSec = 0, title = null, durationSec = 600, distanceM = distanceM, calories = 0f,
            meanHeartRate = 150f, maxHeartRate = 170f, minHeartRate = 120f, meanSpeed = null, maxSpeed = null,
            meanCadence = null, maxCadence = null, altitudeGain = null, altitudeLoss = null, maxAltitude = null,
            minAltitude = null, meanPower = null, maxPower = null, vo2Max = null, stepCount = null, sampleCount = 0,
            routePointCount = 0, sourceAppId = sourceAppId, sourceDeviceId = null, updatedEpochMs = null,
            source = source, heartRateSource = heartRateSource,
        )

    /** One sample a second for [seconds] s: HR 140 + s/10 (repeating every 400 s), 2.5 m/s (6:40/km); strap where [fromStrap]. */
    private fun samples(seconds: Int, fromStrap: (Int) -> Boolean? = { null }) = (0 until seconds).map { second ->
        Sample(
            t = start + second * 1000L, hr = 140f + (second / 10) % 40, cadence = 170f, speed = 2.5f, power = null,
            hrFromStrap = fromStrap(second), watchHr = if (fromStrap(second) == true) 139f else null,
        )
    }

    private fun rows(table: String) = table.lines().dropWhile { !it.startsWith("time,") }.drop(1)

    // ---- heart-rate source ---- //

    @Test
    fun source_samsungWatchOnly() {
        val text = RunHeartRate.sourceText(run(), samples(60))
        assertEquals(RunHeartRate.Source.WATCH, RunHeartRate.source(run(), samples(60)))
        assertTrue(text, text.startsWith("Heart rate source: the Samsung watch's optical wrist sensor."))
        assertTrue(text, "No chest strap" in text)
    }

    @Test
    fun source_garminSaysFileCannotTell() {
        val text = RunHeartRate.sourceText(run(source = SOURCE_GARMIN_FIT), samples(60))
        assertTrue(text, "Garmin watch" in text && "does not say which" in text)
    }

    @Test
    fun source_healthConnectNamesTheApp() {
        val text = RunHeartRate.sourceText(run(source = SOURCE_HEALTH_CONNECT, sourceAppId = "com.sec.android.app.shealth"), samples(60))
        assertTrue(text, "com.sec.android.app.shealth" in text && "Health Connect" in text)
    }

    @Test
    fun source_strapForWholeRun() {
        val strapRun = run(heartRateSource = "Polar H10")
        val all = samples(60) { true }
        assertEquals(RunHeartRate.Source.STRAP, RunHeartRate.source(strapRun, all))
        assertEquals(
            "Heart rate source: Polar H10 chest strap for the whole run. Its readings replaced the Samsung watch's optical wrist sensor.",
            RunHeartRate.sourceText(strapRun, all),
        )
    }

    @Test
    fun source_mergedListsTheWatchGaps() {
        val strapRun = run(heartRateSource = "Polar H10")
        // Watch for the first 30 s and from 300 to 359 s; strap elsewhere.
        val merged = samples(600) { second -> if (second < 30 || second in 300..359) null else true }
        assertEquals(RunHeartRate.Source.MERGED, RunHeartRate.source(strapRun, merged))
        val text = RunHeartRate.sourceText(strapRun, merged, watchMarkedInTable = true)
        assertTrue(text, text.startsWith("Heart rate source: Polar H10 chest strap for 85% of the time with a reading."))
        assertTrue(text, "the Samsung watch's optical wrist sensor filled the gap (2 gaps, elapsed time: 0:00–0:29, 5:00–5:59)" in text)
        assertTrue(text, "marked * in the heart-rate table" in text)
        assertFalse(RunHeartRate.sourceText(strapRun, merged).contains("marked *"))
    }

    @Test
    fun source_strapMergedBeforeReadingsWereFlaggedIsAllStrap() {
        val legacy = run(heartRateSource = "Polar H10")
        assertEquals(RunHeartRate.Source.STRAP, RunHeartRate.source(legacy, samples(60)))
        assertTrue(RunHeartRate.sourceText(legacy, samples(60)).contains("chest strap for the whole run"))
    }

    /** Samsung-style log: a heart-rate row each second and a speed row 400 ms later. */
    private fun interleaved(seconds: Int, strapFrom: Int) = (0 until seconds).flatMap { second ->
        val strap = second >= strapFrom
        val t = start + second * 1000L
        listOf(
            Sample(t = t, hr = if (strap) 150f else 140f, cadence = null, speed = null, power = null, hrFromStrap = if (strap) true else null, watchHr = if (strap) 140f else null),
            // A merge writes the strap's reading on speed rows too; in a gap they keep no heart rate.
            Sample(t = t + 400, hr = if (strap) 150f else null, cadence = 170f, speed = 2.5f, power = null, hrFromStrap = if (strap) true else null, watchHr = null),
        )
    }

    @Test
    fun source_interleavedRowsCountTimeNotRows() {
        // Watch for the first 120 s, strap for the other 480 s: 80% of the time.
        val text = RunHeartRate.sourceText(run(heartRateSource = "Polar H10"), interleaved(600, strapFrom = 120))
        assertTrue(text, "for 80% of the time" in text && "0:00–1:59" in text)
    }

    @Test
    fun table_interleavedRowsMarkWatchTimeAndSayEveryReading() {
        val table = RunHeartRate.table(interleaved(60, strapFrom = 4), start, distanceM = null, markWatch = true, maxRows = 12)!!
        // 5 s rows: 0:00 holds 4 s of watch and 1 s of strap, so it is the watch's.
        assertTrue(table, rows(table)[0].startsWith("0:00,142*,6:40,"))
        assertTrue(table, rows(table)[1].startsWith("0:05,150,6:40,"))
        val short = RunHeartRate.table(interleaved(60, strapFrom = 0), start, distanceM = null)!!
        assertTrue(short, "Resolution: every reading as recorded (readings came about every 1 s)." in short)
    }

    @Test
    fun source_mergedNeverClaimsAHundredPercent() {
        val merged = samples(600) { second -> if (second == 0) null else true }
        val text = RunHeartRate.sourceText(run(heartRateSource = "Polar H10"), merged)
        assertTrue(text, "for 99% of the time" in text && "1 gap," in text)
    }

    // ---- table ---- //

    @Test
    fun table_shortRunEverySecondWithPaceAndDistance() {
        val table = RunHeartRate.table(samples(120), start, distanceM = 300f)!!
        val lines = rows(table)
        assertTrue(table, "Resolution: every reading as recorded" in table)
        assertTrue(table, table.lines().contains("time,hr,pace,km"))
        assertEquals(120, lines.size)
        // 119 s at 2.5 m/s = 297.5 m, scaled to 300 m; pace scaled the same way.
        assertEquals("0:00,140,6:37,0.00", lines.first())
        assertEquals("1:59,151,6:37,0.30", lines.last())
    }

    @Test
    fun table_longRunIsAveragedAndCapped() {
        // 2 hours at 1 s → 10 s steps, at most MAX_ROWS rows.
        val table = RunHeartRate.table(samples(7200), start, distanceM = null)!!
        val lines = rows(table)
        assertTrue(table, "averaged over 10 s" in table)
        assertTrue(lines.size <= RunHeartRate.MAX_ROWS)
        assertEquals(720, lines.size)
        assertEquals("0:00,140,6:40,0.00", lines[0])
        // Second row: the average of 141 for seconds 10–19.
        assertTrue(lines[1], lines[1].startsWith("0:10,141,"))
        assertTrue(lines.last(), lines.last().startsWith("1:59:50,"))
    }

    @Test
    fun table_oneHourRunGetsFiveSeconds() {
        val table = RunHeartRate.table(samples(3600), start, distanceM = null)!!
        assertTrue(table, "averaged over 5 s" in table)
        assertEquals(720, rows(table).size)
    }

    @Test
    fun table_customCapPicksCoarserStep() {
        val table = RunHeartRate.table(samples(600), start, distanceM = null, maxRows = 50)!!
        assertTrue(table, "averaged over 15 s" in table && "within 50 rows" in table)
        assertEquals(40, rows(table).size)
    }

    @Test
    fun table_longPauseDoesNotCoarsenTheTable() {
        // 15 minutes of running split by a 2-hour pause: 900 seconds with a reading.
        val before = samples(450)
        val after = samples(450).map { it.copy(t = it.t + 450_000L + 7_200_000L) }
        val table = RunHeartRate.table(before + after, start, distanceM = null)!!
        assertTrue(table, "averaged over 2 s" in table)
        assertEquals(450, rows(table).size)
    }

    @Test
    fun table_threeSecondRecordingKeepsEveryReading() {
        val every3 = (0 until 180 step 3).map { Sample(t = start + it * 1000L, hr = 150f, cadence = null, speed = null, power = null) }
        val table = RunHeartRate.table(every3, start, distanceM = null)!!
        assertTrue(table, "every reading as recorded (readings came about every 3 s)" in table)
        assertEquals(60, rows(table).size)
    }

    @Test
    fun table_offsetSpeedRowsKeepThePace() {
        // Heart rate on whole seconds, speed rows drifting so some seconds have none.
        val hr = (0 until 30).map { Sample(t = start + it * 1000L, hr = 150f, cadence = null, speed = null, power = null) }
        val speed = (0 until 20).map { Sample(t = start + 900 + it * 1450L, hr = null, cadence = null, speed = 2.5f, power = null) }
        val lines = rows(RunHeartRate.table(hr + speed, start, distanceM = null)!!)
        assertTrue(lines.joinToString("\n"), lines.all { it.split(',')[2] == "6:40" })
    }

    @Test
    fun table_speedLogCoveringLittleOfTheRunIsNotStretched() {
        // 5 km run, but speed was only logged for the first 2 minutes (300 m).
        val partial = samples(600).mapIndexed { i, sample -> if (i < 120) sample else sample.copy(speed = null) }
        val lines = rows(RunHeartRate.table(partial, start, distanceM = 5000f)!!)
        assertTrue(lines[60], lines[60].split(',')[2] == "6:40")
    }

    @Test
    fun table_withoutSpeedHasOnlyTimeAndHr() {
        val noSpeed = samples(60).map { it.copy(speed = null) }
        val table = RunHeartRate.table(noSpeed, start, distanceM = null)!!
        assertTrue(table, table.lines().contains("time,hr"))
        assertFalse(table, "pace" in table)
        assertEquals("0:59,145", rows(table).last())
    }

    @Test
    fun table_marksWatchRowsInAMerge() {
        val merged = samples(60) { second -> if (second < 10) null else true }
        val table = RunHeartRate.table(merged, start, distanceM = null, markWatch = true)!!
        assertTrue(table, RunHeartRate.WATCH_MARK_LEGEND in table)
        assertTrue(rows(table)[0], rows(table)[0].startsWith("0:00,140*,"))
        assertTrue(rows(table)[10], rows(table)[10].startsWith("0:10,141,"))
    }

    @Test
    fun table_pausesLeaveGapsAndDistanceCarriesOn() {
        // 60 s running, a 2-minute pause with nothing logged, then 60 s more.
        val first = samples(60)
        val second = samples(60).map { it.copy(t = it.t + 180_000) }
        val lines = rows(RunHeartRate.table(first + second, start, distanceM = null)!!)
        assertEquals(120, lines.size)
        assertTrue(lines[60], lines[60].startsWith("3:00,"))
        // The pause adds no distance: 59 s × 2.5 m/s before it, the same again after.
        assertEquals(0.295, lines.last().substringAfterLast(',').toDouble(), 0.006)
    }

    @Test
    fun table_sparseReadingsKeepTheirSpacing() {
        // Health Connect-style: one reading every 5 s, no speed.
        val sparse = (0 until 600 step 5).map { Sample(t = start + it * 1000L, hr = 150f, cadence = null, speed = null, power = null) }
        val table = RunHeartRate.table(sparse, start, distanceM = null)!!
        assertTrue(table, "every reading as recorded (readings came about every 5 s)" in table)
        assertEquals(120, rows(table).size)
    }

    @Test
    fun table_nullWithTooFewReadings() {
        assertNull(RunHeartRate.table(samples(5), start, distanceM = null))
        assertNull(RunHeartRate.table(samples(60).map { it.copy(hr = 0f) }, start, distanceM = null))
    }

    // ---- notes ---- //

    @Test
    fun notes_labelledAsTheAthletesOwn() {
        assertEquals(
            "${RunNotes.HEADER}:\n12 °C, light rain. Vaporfly. Legs heavy after yesterday's upper-body lifting.",
            RunNotes.promptText("  12 °C, light rain. Vaporfly. Legs heavy after yesterday's upper-body lifting.\n"),
        )
        assertTrue(RunNotes.HEADER.contains("typed by the athlete"))
    }

    @Test
    fun notes_blankGivesNothing() {
        assertNull(RunNotes.promptText(null))
        assertNull(RunNotes.promptText(" \n "))
    }

    @Test
    fun table_strapPauseRowsHaveNoPace() {
        // Running 0-199 s, paused 200-259 s (the strap recorded on), running again from 260 s.
        val watch = samples(400).filter { (it.t - start) / 1000 !in 200..259 }
        val pause = (203..257).map { Sample(t = start + it * 1000L, hr = 110f, cadence = null, speed = null, power = null, hrFromStrap = true, strapOnly = true) }
        val lines = rows(RunHeartRate.table((watch + pause).sortedBy { it.t }, start, distanceM = null)!!)
        val pauseLines = lines.filter { it.split(',')[1] == "110" }
        assertEquals(55, pauseLines.size)
        assertTrue(pauseLines.joinToString("\n"), pauseLines.all { it.split(',')[2] == "–" })
    }
}
