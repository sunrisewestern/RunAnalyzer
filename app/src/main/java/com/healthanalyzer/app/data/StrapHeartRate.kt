package com.healthanalyzer.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.healthanalyzer.app.samsung.SyncedRun
import java.util.Locale

/**
 * Heart rate recorded by a chest strap (Polar H10): either in the strap's own memory and
 * downloaded after the run, or streamed live to the phone ([phoneCopy]). Kept apart from runs: a
 * strap can't be read again once its recording is deleted, and the run it belongs to may arrive
 * later (or again) from the watch.
 */
@Entity(tableName = "strap_recordings")
data class StrapRecordingEntity(
    /** Strap device id + "#" + start epoch ms, + "#phone" for a [phoneCopy]. */
    @PrimaryKey val id: String,
    val deviceId: String,
    /** Shown on the runs it is used for, e.g. "Polar H10". */
    val deviceName: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    /** Seconds between readings (1 or 5 on the H10). */
    val intervalSec: Int,
    /** One reading per interval from [startEpochMs], bpm, comma-separated; 0 = no reading. */
    val bpmCsv: String,
    val importedEpochMs: Long,
    /** Streamed to the phone during the run rather than downloaded from the strap's memory. */
    @ColumnInfo(defaultValue = "0") val phoneCopy: Boolean = false,
    /** RR intervals in ms, in order, comma-separated; -1 marks a break in the connection. Phone copies only. */
    val rrMsCsv: String? = null,
) {
    /** (epoch ms, bpm) of every valid reading, oldest first. */
    fun readings(): List<Pair<Long, Float>> = bpmCsv.split(',').mapIndexedNotNull { i, text ->
        val bpm = text.trim().toIntOrNull()?.takeIf { it in MIN_BPM..MAX_BPM } ?: return@mapIndexedNotNull null
        startEpochMs + i * intervalSec * 1000L to bpm.toFloat()
    }

    companion object {
        /** Readings outside this range are contact dropouts, not heart rate. */
        const val MIN_BPM = 25
        const val MAX_BPM = 240

        fun of(deviceId: String, deviceName: String, startEpochMs: Long, intervalSec: Int, bpm: List<Int>, nowMs: Long) =
            StrapRecordingEntity(
                id = "$deviceId#$startEpochMs",
                deviceId = deviceId,
                deviceName = deviceName,
                startEpochMs = startEpochMs,
                endEpochMs = startEpochMs + bpm.size * intervalSec * 1000L,
                intervalSec = intervalSec,
                bpmCsv = bpm.joinToString(","),
                importedEpochMs = nowMs,
            )
    }
}

/**
 * Puts strap heart rate into a run recorded by a watch. Everything else (GPS, pace, cadence,
 * power, Samsung's metrics) stays as the watch recorded it.
 */
object StrapMerge {
    /** Share of the run the strap must cover before its heart rate replaces the watch's. */
    const val MIN_COVERAGE = 0.8

    /**
     * Returns [run] with heart rate from [recordings] when they cover at least [MIN_COVERAGE] of
     * it, otherwise [run] itself (the same instance, so callers can tell nothing changed).
     */
    fun merge(run: SyncedRun, recordings: List<StrapRecordingEntity>): SyncedRun {
        val startMs = run.run.startEpochMs
        val endMs = run.run.endEpochMs
        val durationMs = endMs - startMs
        if (durationMs <= 0) return run
        // Only recordings with readings inside the run, so an empty one can't set the interval or name.
        val usable = recordings.filter { recording -> recording.readings().any { it.first in startMs..endMs } }
        if (usable.isEmpty()) return run
        val points = pooledReadings(usable, startMs, endMs)
        if (points.size < 2) return run
        // The coarser interval, so 5 s readings aren't counted as gaps when mixed with 1 s ones.
        val intervalMs = usable.maxOf { it.intervalSec } * 1000L
        if (coverage(points, intervalMs, durationMs) < MIN_COVERAGE) return run

        val values = points.map { it.second }
        val merged = run.run.copy(
            meanHeartRate = values.average().toFloat(),
            maxHeartRate = values.max(),
            minHeartRate = values.min(),
            heartRateSource = (usable.firstOrNull { !it.phoneCopy } ?: usable.first()).deviceName,
        )
        // What an earlier merge added from the strap alone (pauses, a run without samples) is made again below.
        val watchSamples = run.samples.filterNot { it.strapOnly == true }
        val samples = if (watchSamples.isEmpty()) {
            points.map { (t, bpm) -> Sample(t = t, hr = bpm, cadence = null, speed = null, power = null, hrFromStrap = true, strapOnly = true) }
        } else {
            val tolerance = maxOf(2 * intervalMs, MIN_TOLERANCE_MS)
            val replaced = watchSamples.map { sample ->
                // A run merged before keeps the watch's reading in watchHr.
                val watch = if (sample.hrFromStrap == true) sample.watchHr else sample.hr
                val fromStrap = nearest(points, sample.t, tolerance)
                // Where the strap has a gap (late start, lost contact) the watch's reading stays.
                if (fromStrap == null) {
                    sample.copy(hr = watch, hrFromStrap = null, watchHr = null)
                } else {
                    sample.copy(hr = fromStrap, hrFromStrap = true, watchHr = watch)
                }
            }
            (replaced + pauseFill(points, replaced.map { it.t }, startMs, endMs)).sortedBy { it.t }
        }
        return run.copy(run = merged.copy(sampleCount = samples.size), samples = samples)
    }

    /**
     * Strap readings where the watch logged nothing for more than [FILL_GAP_MS] (it logs nothing
     * while paused), as samples of their own, so the heart rate carries on through a stop. Readings
     * within [FILL_MARGIN_MS] of a watch sample are left out: that sample has the strap's reading.
     * [points] must be sorted by time.
     */
    internal fun pauseFill(points: List<Pair<Long, Float>>, sampleTimes: List<Long>, startMs: Long, endMs: Long): List<Sample> {
        // A gap runs between watch samples, or from the run's own start or to its end where the watch has none.
        val times = sampleTimes.distinct().sorted()
        val bounds = buildList {
            if (times.none { it <= startMs }) add(Bound(startMs, isSample = false))
            times.forEach { add(Bound(it, isSample = true)) }
            if (times.none { it >= endMs }) add(Bound(endMs, isSample = false))
        }
        return bounds.zipWithNext()
            .filter { (from, to) -> to.t - from.t > FILL_GAP_MS }
            .flatMap { (from, to) ->
                // The run's own start and end need no margin.
                val first = if (from.isSample) from.t + FILL_MARGIN_MS + 1 else from.t
                val last = if (to.isSample) to.t - FILL_MARGIN_MS - 1 else to.t
                val firstIndex = points.binarySearch { it.first.compareTo(first) }.let { if (it >= 0) it else -it - 1 }
                (firstIndex until points.size).asSequence()
                    .map { points[it] }
                    .takeWhile { it.first <= last }
                    .map { (t, bpm) -> Sample(t = t, hr = bpm, cadence = null, speed = null, power = null, hrFromStrap = true, strapOnly = true) }
                    .toList()
            }
    }

    private data class Bound(val t: Long, val isSample: Boolean)

    /**
     * Readings between [startMs] and [endMs], oldest first. The strap's own recordings win; a phone
     * copy (streamed live) fills the slots where they have no reading and the time they don't
     * cover, or stands in when there is no own recording.
     */
    internal fun pooledReadings(recordings: List<StrapRecordingEntity>, startMs: Long, endMs: Long): List<Pair<Long, Float>> {
        fun inRun(list: List<StrapRecordingEntity>) = list.flatMap { it.readings() }
            .filter { it.first in startMs..endMs }
            .sortedBy { it.first }
            .distinctBy { it.first }
        val ownRecordings = recordings.filter { !it.phoneCopy }
        val own = inRun(ownRecordings)
        val phone = inRun(recordings.filter { it.phoneCopy })
        if (own.isEmpty()) return phone
        if (phone.isEmpty()) return own
        // A phone reading is used unless it falls on a slot of the strap's own recording that has a reading.
        val ownSlots = ownRecordings.map { recording ->
            recording to recording.bpmCsv.split(',').map { it.trim().toIntOrNull() ?: 0 }
        }
        val fill = phone.filter { (t, _) ->
            ownSlots.none { (recording, values) ->
                val intervalMs = recording.intervalSec * 1000L
                if (t < recording.startEpochMs - intervalMs / 2 || t >= recording.endEpochMs) return@none false
                val slot = ((t - recording.startEpochMs + intervalMs / 2) / intervalMs).toInt()
                values.getOrNull(slot)?.let { it in StrapRecordingEntity.MIN_BPM..StrapRecordingEntity.MAX_BPM } == true
            }
        }
        return (own + fill).sortedBy { it.first }.distinctBy { it.first }
    }

    /** Time the readings cover, as a share of [durationMs]; a gap over 3 intervals counts as missing. */
    internal fun coverage(points: List<Pair<Long, Float>>, intervalMs: Long, durationMs: Long): Double {
        val covered = points.zipWithNext { a, b -> b.first - a.first }
            .filter { it <= 3 * intervalMs }
            .sum() + intervalMs
        return minOf(1.0, covered.toDouble() / durationMs)
    }

    /** Value of the reading closest to [t], or null when none is within [toleranceMs]. */
    internal fun nearest(points: List<Pair<Long, Float>>, t: Long, toleranceMs: Long): Float? {
        val index = points.binarySearch { it.first.compareTo(t) }
        if (index >= 0) return points[index].second
        val insertAt = -index - 1
        val best = listOfNotNull(points.getOrNull(insertAt - 1), points.getOrNull(insertAt))
            .minByOrNull { kotlin.math.abs(it.first - t) } ?: return null
        return best.second.takeIf { kotlin.math.abs(best.first - t) <= toleranceMs }
    }

    private const val MIN_TOLERANCE_MS = 2_500L

    /** A watch log gap longer than this is a pause (as in RunAnalysis), filled from the strap. */
    internal const val FILL_GAP_MS = 10_000L

    /** How close to a watch sample a reading must be to count as already used by it, for 1 s and 5 s straps alike. */
    private const val FILL_MARGIN_MS = 2_500L
}

/**
 * Chest strap vs watch heart rate over the samples of a run merged by [StrapMerge], where
 * [Sample.hr] is the strap's reading and [Sample.watchHr] the watch's.
 */
data class HeartRateComparison(
    /** Samples where both devices had a reading. */
    val pairs: Int,
    val strapMean: Double,
    val watchMean: Double,
    val strapMax: Double,
    val watchMax: Double,
    /** Mean of |watch − strap|. */
    val meanAbsDiff: Double,
    /** Share of paired samples where the devices are within [CLOSE_BPM]. */
    val withinClose: Double,
    /** Average of each device per [bucketSec] from the run's start; buckets without pairs are left out. */
    val buckets: List<Bucket>,
    val bucketSec: Int,
) {
    data class Bucket(val startSec: Long, val strap: Double, val watch: Double)

    /** Watch average minus strap average: negative when the watch reads low. */
    val meanDiff: Double get() = watchMean - strapMean

    /** The bucket where the devices differ most, or null when there are none. */
    val widestGap: Bucket? get() = buckets.maxByOrNull { kotlin.math.abs(it.watch - it.strap) }

    /** Text for an AI prompt: the summary, then the devices side by side over time. */
    fun promptText(strapName: String, watchName: String): String = buildString {
        fun fmt(pattern: String, value: Double) = String.format(Locale.US, pattern, value)
        fun bpm(value: Double) = "${fmt("%.0f", value)} bpm"
        val unit = if (bucketSec == 60) "minute" else "$bucketSec s"
        appendLine("Heart rate from two devices on this run ($strapName chest strap, used for this run's heart rate, vs $watchName):")
        appendLine("- Compared: $pairs paired readings")
        appendLine("- Average: strap ${bpm(strapMean)}, watch ${bpm(watchMean)} (watch ${signed(meanDiff)} bpm)")
        appendLine("- Max: strap ${bpm(strapMax)}, watch ${bpm(watchMax)}")
        appendLine("- Typical difference: ${fmt("%.1f", meanAbsDiff)} bpm; within ±$CLOSE_BPM bpm ${fmt("%.0f", withinClose * 100)}% of the time")
        widestGap?.let {
            appendLine("- Largest gap: at ${clock(it.startSec)}, strap ${bpm(it.strap)} vs watch ${bpm(it.watch)}")
        }
        appendLine("Per $unit from the start of the run (time: strap / watch, bpm):")
        buckets.forEach { appendLine("${clock(it.startSec)}: ${fmt("%.0f", it.strap)} / ${fmt("%.0f", it.watch)}") }
        append(
            "Compare the two devices: how well they agree, where and why they differ (start-up lag, " +
                "cadence lock, arm movement, strap contact), and which to trust for this run's zones and effort.",
        )
    }

    companion object {
        const val CLOSE_BPM = 5

        /** Most rows the per-time table gets; longer runs use longer buckets. */
        private const val MAX_BUCKETS = 120

        /**
         * Compares the devices over the samples where the strap's reading replaced the watch's and
         * both are plausible; null when fewer than [minPairs]. Times count from [runStartMs].
         */
        fun of(samples: List<Sample>, runStartMs: Long, minPairs: Int = 10): HeartRateComparison? {
            val valid = StrapRecordingEntity.MIN_BPM.toFloat()..StrapRecordingEntity.MAX_BPM.toFloat()
            val paired = samples.mapNotNull { sample ->
                if (sample.hrFromStrap != true) return@mapNotNull null
                val strap = sample.hr?.takeIf { it in valid } ?: return@mapNotNull null
                val watch = sample.watchHr?.takeIf { it in valid } ?: return@mapNotNull null
                Triple(sample.t, strap.toDouble(), watch.toDouble())
            }.sortedBy { it.first }.distinctBy { it.first }
            if (paired.size < minPairs) return null
            val spanSec = maxOf(0L, (paired.last().first - runStartMs) / 1000)
            // Whole minutes, longer when needed to keep the table within MAX_BUCKETS rows.
            val bucketSec = maxOf(60, (((spanSec + 1 + MAX_BUCKETS - 1) / MAX_BUCKETS + 59) / 60 * 60).toInt())
            val buckets = paired.groupBy { maxOf(0L, it.first - runStartMs) / 1000 / bucketSec }
                .toSortedMap()
                .map { (index, group) ->
                    Bucket(index * bucketSec, group.map { it.second }.average(), group.map { it.third }.average())
                }
            val diffs = paired.map { kotlin.math.abs(it.third - it.second) }
            return HeartRateComparison(
                pairs = paired.size,
                strapMean = paired.map { it.second }.average(),
                watchMean = paired.map { it.third }.average(),
                strapMax = paired.maxOf { it.second },
                watchMax = paired.maxOf { it.third },
                meanAbsDiff = diffs.average(),
                withinClose = diffs.count { it <= CLOSE_BPM }.toDouble() / diffs.size,
                buckets = buckets,
                bucketSec = bucketSec,
            )
        }

        private fun signed(value: Double) =
            (if (value >= 0) "+" else "−") + String.format(Locale.US, "%.1f", kotlin.math.abs(value))

        /** Elapsed time as m:ss, or h:mm:ss past an hour. */
        fun clock(seconds: Long): String {
            val hours = seconds / 3600
            val minutes = seconds % 3600 / 60
            val secs = seconds % 60
            return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, secs) else "%d:%02d".format(minutes, secs)
        }
    }
}
