package com.healthanalyzer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.healthanalyzer.app.samsung.SyncedRun

/**
 * Heart rate recorded by a chest strap (Polar H10) in its own memory, downloaded after the run.
 * Kept apart from runs: a strap can't be read again once its recording is deleted, and the run
 * it belongs to may arrive later (or again) from the watch.
 */
@Entity(tableName = "strap_recordings")
data class StrapRecordingEntity(
    /** Strap device id + "#" + start epoch ms. */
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
        val usable = recordings.filter { it.startEpochMs < endMs && it.endEpochMs > startMs }
        if (usable.isEmpty()) return run
        val points = usable.flatMap { it.readings() }
            .filter { it.first in startMs..endMs }
            .sortedBy { it.first }
            .distinctBy { it.first }
        if (points.size < 2) return run
        // The coarser interval, so 5 s readings aren't counted as gaps when mixed with 1 s ones.
        val intervalMs = usable.maxOf { it.intervalSec } * 1000L
        if (coverage(points, intervalMs, durationMs) < MIN_COVERAGE) return run

        val values = points.map { it.second }
        val merged = run.run.copy(
            meanHeartRate = values.average().toFloat(),
            maxHeartRate = values.max(),
            minHeartRate = values.min(),
            heartRateSource = usable.first().deviceName,
        )
        val samples = if (run.samples.isEmpty()) {
            points.map { (t, bpm) -> Sample(t = t, hr = bpm, cadence = null, speed = null, power = null) }
        } else {
            val tolerance = maxOf(2 * intervalMs, MIN_TOLERANCE_MS)
            // Where the strap has a gap (late start, lost contact) the watch's reading stays.
            run.samples.map { it.copy(hr = nearest(points, it.t, tolerance) ?: it.hr) }
        }
        return run.copy(run = merged.copy(sampleCount = samples.size), samples = samples)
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
}
