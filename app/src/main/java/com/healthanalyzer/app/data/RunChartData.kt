package com.healthanalyzer.app.data

/** What the run detail chart can plot. */
enum class RunSeries(val label: String, val unit: String) {
    PACE("Pace", "/km"),
    HEART_RATE("Heart rate", "bpm"),
    WATCH_HR("Watch HR", "bpm"),
    ELEVATION("Elevation", "m"),
    CADENCE("Cadence", "spm"),
}

/** One plotted value, [sec] after the run's start. */
data class SeriesPoint(val sec: Double, val value: Double)

/**
 * A run's time series, ready to draw: averaged into at most about [MAX_POINTS] points and split
 * into segments where there is no data (pauses, dropouts), so lines don't bridge them. Pure JVM.
 */
class RunChartData(
    val durationSec: Double,
    /** Only series with data; each is a list of unbroken segments. */
    val series: Map<RunSeries, List<List<SeriesPoint>>>,
) {
    val available: List<RunSeries> get() = RunSeries.entries.filter { it in series }

    /** All points of [kind], or an empty list. */
    fun points(kind: RunSeries): List<SeriesPoint> = series[kind].orEmpty().flatten()

    /** The value of [kind] nearest to [sec], or null when none is within a bucket or two. */
    fun valueAt(kind: RunSeries, sec: Double): Double? {
        val nearest = points(kind).minByOrNull { kotlin.math.abs(it.sec - sec) } ?: return null
        return nearest.value.takeIf { kotlin.math.abs(nearest.sec - sec) <= maxOf(MIN_GAP_SEC, durationSec / MAX_POINTS * 2) }
    }

    companion object {
        const val MAX_POINTS = 400

        /** A gap longer than this (or two buckets) breaks a line. */
        private const val MIN_GAP_SEC = 30.0

        /** Slower than this is standing still, not running (20:00/km). */
        private const val SLOWEST_PACE = 1200.0

        /** Pace is noisy second to second: averaged over about this long. */
        private const val PACE_SMOOTH_SEC = 20.0

        fun build(run: RunEntity, samples: List<Sample>, route: List<RoutePoint>): RunChartData {
            val startMs = run.startEpochMs
            val sorted = samples.sortedBy { it.t }
            val lastMs = listOfNotNull(sorted.lastOrNull()?.t, route.maxOfOrNull { it.t }, run.endEpochMs).max()
            val durationSec = maxOf(1.0, (lastMs - startMs) / 1000.0)
            val bucketSec = maxOf(1.0, durationSec / MAX_POINTS)
            val validHr = StrapRecordingEntity.MIN_BPM.toFloat()..StrapRecordingEntity.MAX_BPM.toFloat()

            fun fromSamples(value: (Sample) -> Double?) = sorted.mapNotNull { sample ->
                value(sample)?.takeIf { it.isFinite() }?.let { SeriesPoint((sample.t - startMs) / 1000.0, it) }
            }

            // In a run with strap heart rate, a sample the strap didn't replace holds the watch's own reading.
            val strapMerged = sorted.any { it.hrFromStrap == true }
            val raw = mapOf(
                RunSeries.PACE to fromSamples { sample ->
                    sample.speed?.takeIf { it > 0f }?.let { 1000.0 / it }?.takeIf { it <= SLOWEST_PACE }
                },
                RunSeries.HEART_RATE to fromSamples { sample -> sample.hr?.takeIf { it in validHr }?.toDouble() },
                RunSeries.WATCH_HR to if (!strapMerged) emptyList() else fromSamples { sample ->
                    val watch = if (sample.hrFromStrap == true) sample.watchHr else sample.hr
                    watch?.takeIf { it in validHr }?.toDouble()
                },
                RunSeries.CADENCE to fromSamples { sample -> sample.cadence?.takeIf { it > 0f }?.toDouble() },
                RunSeries.ELEVATION to route.sortedBy { it.t }.mapNotNull { point ->
                    point.alt?.takeIf { it.isFinite() }?.let { SeriesPoint((point.t - startMs) / 1000.0, it.toDouble()) }
                },
            )
            val series = raw.mapValues { (kind, points) ->
                val averaged = bucket(points, bucketSec)
                val smoothed = if (kind == RunSeries.PACE) smooth(averaged, PACE_SMOOTH_SEC) else averaged
                segments(smoothed, maxOf(MIN_GAP_SEC, 2 * bucketSec))
            }.filterValues { segments -> segments.sumOf { it.size } >= 2 }
            return RunChartData(durationSec, series)
        }

        /** Mean of the points in each [bucketSec] slot, placed at the slot's mean time. */
        internal fun bucket(points: List<SeriesPoint>, bucketSec: Double): List<SeriesPoint> =
            points.groupBy { (it.sec / bucketSec).toLong() }
                .toSortedMap()
                .map { (_, group) -> SeriesPoint(group.map { it.sec }.average(), group.map { it.value }.average()) }

        /** Moving average over [windowSec] centred on each point. */
        internal fun smooth(points: List<SeriesPoint>, windowSec: Double): List<SeriesPoint> =
            points.map { point ->
                val near = points.filter { kotlin.math.abs(it.sec - point.sec) <= windowSec / 2 }
                point.copy(value = near.map { it.value }.average())
            }

        /** Splits [points] wherever consecutive ones are more than [maxGapSec] apart. */
        internal fun segments(points: List<SeriesPoint>, maxGapSec: Double): List<List<SeriesPoint>> {
            val result = mutableListOf<MutableList<SeriesPoint>>()
            points.forEach { point ->
                val current = result.lastOrNull()
                if (current == null || point.sec - current.last().sec > maxGapSec) result += mutableListOf(point) else current += point
            }
            return result
        }
    }
}
