package com.healthanalyzer.app.ai

import com.healthanalyzer.app.data.RunEntity
import com.healthanalyzer.app.data.SOURCE_GARMIN_FIT
import com.healthanalyzer.app.data.SOURCE_HEALTH_CONNECT
import com.healthanalyzer.app.data.Sample
import com.healthanalyzer.app.data.StrapRecordingEntity
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A run's heart rate for the {{run}} prompt: which device it came from, and a compact table of
 * heart rate (with pace and distance where the run has speed) over the run.
 */
object RunHeartRate {
    enum class Source {
        /** The watch's own sensor; no chest strap recording was merged in. */
        WATCH,

        /** A chest strap for every reading. */
        STRAP,

        /** A chest strap, with its gaps filled from the watch. */
        MERGED,
    }

    /**
     * Most rows the table gets. Readings are averaged over the shortest of [STEPS] that keeps
     * the table within it: every second up to ~12 minutes of recording, 5 s up to ~1 hour,
     * 10 s up to ~2 hours, 20 s up to ~4 hours. A row such as `45:10,162,5:23,8.42` is about
     * 12–15 tokens, so the largest table is about 9–11k tokens; a 30-minute run about 5k.
     */
    const val MAX_ROWS = 750

    /** Column note in [table] when it marks the watch's readings with *. */
    const val WATCH_MARK_LEGEND = "* = mostly the watch's reading, where the strap had a gap"

    /** Below this many seconds with a reading there is no table. */
    const val MIN_READINGS = 10

    private val STEPS = listOf(1, 2, 3, 5, 10, 15, 20, 30, 60, 120, 300)

    /** Rows arrive about once a second while recording; a longer gap between speed rows is a pause. */
    private const val MAX_GAP_SEC = 10

    /** Below this speed (m/s) the runner is standing, so no pace is shown. */
    private const val MIN_SPEED = 0.5

    /**
     * Speeds are scaled so their distance matches the run's total, as in the km splits, but only
     * by up to this factor either way: beyond it the speed log covers too little of the run.
     */
    private const val MAX_SCALE = 2.0

    /** Most strap gaps listed by name; the rest are counted. */
    private const val MAX_GAPS_LISTED = 5

    private val VALID_BPM = StrapRecordingEntity.MIN_BPM.toFloat()..StrapRecordingEntity.MAX_BPM.toFloat()

    /**
     * One second of the run with heart rate: its readings averaged, whether most were the strap's,
     * and whether all were the strap's from where the watch logged nothing (a pause, see StrapMerge.pauseFill).
     */
    internal data class Second(val sec: Long, val bpm: Double, val fromStrap: Boolean, val strapOnly: Boolean = false)

    /**
     * Plausible heart-rate readings grouped per second of elapsed time. Samsung logs heart-rate
     * and speed rows apart, and a strap merge writes the strap's reading on both, so counting
     * rows would weigh strap time double; counting seconds doesn't.
     */
    internal fun perSecond(samples: List<Sample>, runStartMs: Long): List<Second> =
        samples.filter { sample -> sample.hr?.let { it in VALID_BPM } == true }
            .groupBy { elapsedSec(it.t, runStartMs) }
            .toSortedMap()
            .map { (sec, group) ->
                Second(
                    sec,
                    group.map { it.hr!!.toDouble() }.average(),
                    group.count { it.hrFromStrap == true } * 2 >= group.size,
                    group.all { it.strapOnly == true },
                )
            }

    fun source(run: RunEntity, samples: List<Sample>): Source = source(run, samples, perSecond(samples, run.startEpochMs))

    private fun source(run: RunEntity, samples: List<Sample>, seconds: List<Second>): Source = when {
        run.heartRateSource == null -> Source.WATCH
        // Runs merged before readings were flagged have a strap name and no flags: all strap.
        samples.none { it.hrFromStrap == true } -> Source.STRAP
        seconds.any { !it.fromStrap } -> Source.MERGED
        else -> Source.STRAP
    }

    /**
     * One line saying where [run]'s heart rate came from. [watchMarkedInTable]: the table from
     * [table] marks the watch's readings, so the line points to it.
     */
    fun sourceText(run: RunEntity, samples: List<Sample>, watchMarkedInTable: Boolean = false): String {
        val watch = HeartRateCompareContext.watchName(run)
        val strap = run.heartRateSource
        val seconds = perSecond(samples, run.startEpochMs)
        val detail = when (source(run, samples, seconds)) {
            Source.WATCH -> watchOnly(run)
            Source.STRAP ->
                "$strap chest strap for the whole run. Its readings replaced $watch's optical wrist sensor."
            Source.MERGED -> {
                val strapShare = seconds.count { it.fromStrap } * 100.0 / seconds.size
                // A merge always has some watch readings, so never round up to 100%.
                val percent = minOf(99, strapShare.roundToInt())
                val gaps = watchGaps(seconds)
                val listed = gaps.take(MAX_GAPS_LISTED).joinToString(", ") { (from, to) -> "${clock(from)}–${clock(to)}" }
                val more = if (gaps.size > MAX_GAPS_LISTED) " and ${gaps.size - MAX_GAPS_LISTED} more" else ""
                val marked = if (watchMarkedInTable) " The watch's readings are marked * in the heart-rate table below." else ""
                "$strap chest strap for $percent% of the time with a reading. Where the strap had no reading " +
                    "(late start, lost contact or early stop), $watch's optical wrist sensor filled the gap " +
                    "(${plural(gaps.size, "gap")}, elapsed time: $listed$more).$marked"
            }
        }
        return "Heart rate source: $detail"
    }

    private fun watchOnly(run: RunEntity): String {
        val noStrap = "No chest strap recording was matched to this run."
        return when (run.sourceOrDefault) {
            SOURCE_GARMIN_FIT ->
                "the Garmin watch's recording: its optical wrist sensor, or a strap paired to the watch (the FIT file does not say which). $noStrap"
            SOURCE_HEALTH_CONNECT ->
                "the watch's own sensor, normally an optical wrist sensor " +
                    "(recorded by ${run.sourceAppId ?: "another app"} and read through Health Connect). $noStrap"
            else -> "the Samsung watch's optical wrist sensor. $noStrap"
        }
    }

    /** Elapsed (start s, end s) of each stretch of the watch's readings in a merged run. */
    private fun watchGaps(seconds: List<Second>): List<Pair<Long, Long>> {
        val gaps = mutableListOf<Pair<Long, Long>>()
        var start: Long? = null
        var last = 0L
        for (second in seconds) {
            if (second.fromStrap) {
                start?.let { gaps += it to last }
                start = null
            } else {
                if (start == null) start = second.sec
                last = second.sec
            }
        }
        start?.let { gaps += it to last }
        return gaps
    }

    /**
     * Heart rate over time as a CSV table: elapsed time, average bpm, and where the run has speed
     * the pace and the distance at that time (scaled to [distanceM], like the km splits).
     * Readings are averaged over a step chosen to keep within [maxRows] rows. [markWatch]: put *
     * after the heart rate of rows where most seconds are the watch's (a strap merge with gaps).
     * Null when the run has fewer than [MIN_READINGS] seconds with heart rate.
     */
    fun table(
        samples: List<Sample>,
        runStartMs: Long,
        distanceM: Float?,
        markWatch: Boolean = false,
        maxRows: Int = MAX_ROWS,
    ): String? {
        val seconds = perSecond(samples, runStartMs)
        if (seconds.size < MIN_READINGS) return null
        val gaps = seconds.zipWithNext { a, b -> b.sec - a.sec }.sorted()
        val recordedEverySec = if (gaps.isEmpty()) 1L else gaps[gaps.size / 2]
        // Rows are counted where there is heart rate, so a long pause doesn't coarsen the table
        // (unless a chest strap recorded through it: then its heart rate is part of the table).
        fun rows(step: Int) = seconds.zipWithNext().count { (a, b) -> a.sec / step != b.sec / step } + 1
        val step = (STEPS.asSequence() + generateSequence(600) { it + 300 })
            .first { it >= recordedEverySec * 0.9 && rows(it) <= maxRows }

        // Distance so far at each speed row, as RunAnalysis integrates it (pauses left out).
        val speedRows = samples.filter { sample -> sample.speed?.let { it.isFinite() && it >= 0 } == true }.sortedBy { it.t }
        val distanceAt = HashMap<Long, Double>()
        var raw = 0.0
        speedRows.zipWithNext { a, b ->
            val dt = (b.t - a.t) / 1000.0
            if (dt > 0 && dt <= MAX_GAP_SEC) raw += b.speed!! * dt
            distanceAt[b.t] = raw
        }
        val hasSpeed = raw > 0
        val scale = distanceM?.takeIf { it > 0 && raw > 0 }?.let { it / raw }
            ?.takeIf { it in 1 / MAX_SCALE..MAX_SCALE } ?: 1.0

        class Bucket {
            var hrSum = 0.0
            var hrCount = 0
            var watchCount = 0
            var movingCount = 0
            var speedSum = 0.0
            var speedCount = 0
            var lastSpeedSec = 0L
            var distance: Double? = null
        }
        val buckets = sortedMapOf<Long, Bucket>()
        for (second in seconds) {
            val bucket = buckets.getOrPut(second.sec / step) { Bucket() }
            bucket.hrSum += second.bpm
            bucket.hrCount++
            if (!second.fromStrap) bucket.watchCount++
            if (!second.strapOnly) bucket.movingCount++
        }
        for (sample in speedRows) {
            val sec = elapsedSec(sample.t, runStartMs)
            val bucket = buckets.getOrPut(sec / step) { Bucket() }
            bucket.speedSum += sample.speed!! * scale
            bucket.speedCount++
            bucket.lastSpeedSec = sec
            // The first speed row, so km matches the row's time.
            if (bucket.distance == null) bucket.distance = (distanceAt[sample.t] ?: 0.0) * scale
        }

        val markedAny = markWatch && buckets.values.any { it.hrCount > 0 && it.watchCount * 2 > it.hrCount }
        return buildString {
            appendLine("Heart rate over time (elapsed time from the start, pauses included; a missing time is a pause or a gap in the recording).")
            val recorded = "readings came about every $recordedEverySec s"
            appendLine(
                if (step <= recordedEverySec * 1.1) "Resolution: every reading as recorded ($recorded)."
                else "Resolution: averaged over $step s ($recorded) to keep the table within $maxRows rows.",
            )
            val columns = mutableListOf("time = elapsed m:ss (h:mm:ss past an hour)", "hr = average bpm" + if (markedAny) " ($WATCH_MARK_LEGEND)" else "")
            if (hasSpeed) {
                columns += "pace = average min:ss per km"
                columns += "km = distance at that time"
            }
            appendLine("Columns: ${columns.joinToString("; ")}.")
            append(if (hasSpeed) "time,hr,pace,km" else "time,hr")
            var lastDistance = 0.0
            var lastSpeed: Double? = null
            var lastSpeedSec = Long.MIN_VALUE / 2
            buckets.forEach { (index, bucket) ->
                bucket.distance?.let { lastDistance = it }
                val ownSpeed = if (bucket.speedCount > 0) bucket.speedSum / bucket.speedCount else null
                // A bucket between offset speed rows takes the last speed, unless the runner had stopped
                // (a chest strap's readings from a pause, or a gap since the last speed row).
                val speed = ownSpeed ?: lastSpeed?.takeIf { bucket.movingCount > 0 && index * step - lastSpeedSec <= MAX_GAP_SEC }
                if (ownSpeed != null) {
                    lastSpeed = ownSpeed
                    lastSpeedSec = bucket.lastSpeedSec
                }
                if (bucket.hrCount == 0) return@forEach
                append('\n')
                append(clock(index * step))
                append(',')
                append((bucket.hrSum / bucket.hrCount).roundToInt())
                if (markedAny && bucket.watchCount * 2 > bucket.hrCount) append('*')
                if (hasSpeed) {
                    append(',')
                    append(if (speed != null && speed >= MIN_SPEED) pace(1000 / speed) else "–")
                    append(',')
                    append(String.format(Locale.US, "%.2f", lastDistance / 1000))
                }
            }
        }
    }

    private fun elapsedSec(t: Long, runStartMs: Long) = ((t - runStartMs) / 1000).coerceAtLeast(0)

    private fun pace(secPerKm: Double): String {
        val seconds = secPerKm.roundToInt()
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    }

    /** Elapsed time as m:ss, or h:mm:ss past an hour. */
    fun clock(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = seconds % 3600 / 60
        val secs = seconds % 60
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
        else String.format(Locale.US, "%d:%02d", minutes, secs)
    }

    private fun plural(count: Int, one: String, many: String = "${one}s") = "$count ${if (count == 1) one else many}"
}
