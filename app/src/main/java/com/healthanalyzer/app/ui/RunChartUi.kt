package com.healthanalyzer.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.data.HeartRateComparison
import com.healthanalyzer.app.data.RunChartData
import com.healthanalyzer.app.data.RunSeries
import com.healthanalyzer.app.data.SeriesPoint
import com.healthanalyzer.app.ui.theme.AiPurple
import com.healthanalyzer.app.ui.theme.GarminBlue
import com.healthanalyzer.app.ui.theme.PulseCoral
import com.healthanalyzer.app.ui.theme.RunnerTealDark

/** Colors for heart-rate zones 1–5. */
private val ZoneColors = listOf(
    Color(0xFF42A5F5),
    Color(0xFF4CAF50),
    Color(0xFFFFC107),
    Color(0xFFFF7043),
    Color(0xFFE53935),
)

private val ElevationColor = Color(0xFF8D9AA5)

private fun seriesColor(kind: RunSeries): Color = when (kind) {
    RunSeries.PACE -> RunnerTealDark
    RunSeries.HEART_RATE -> PulseCoral
    RunSeries.WATCH_HR -> AiPurple
    RunSeries.ELEVATION -> ElevationColor
    RunSeries.CADENCE -> GarminBlue
}

/** One line under the chart: a series' average and best (or highest) value. */
data class SeriesSummary(val averageLabel: String, val average: String, val maxLabel: String, val max: String)

/**
 * Run detail chart: pick up to two series with the chips; the first is scaled on the left axis,
 * the second on the right (series with the same unit share one scale). Heart rate is coloured by
 * zone when [zoneStarts] (bpm where zones 2–5 begin) is known. Tap or drag to read values.
 */
@Composable
fun RunChartCard(
    data: RunChartData,
    zoneStarts: List<Float>?,
    summaries: Map<RunSeries, SeriesSummary>,
    initial: List<RunSeries> = listOf(RunSeries.PACE, RunSeries.HEART_RATE),
) {
    val available = data.available
    if (available.isEmpty()) return
    var selectedNames by rememberSaveable(data) {
        mutableStateOf(initial.filter { it in available }.ifEmpty { available.take(1) }.map { it.name })
    }
    val selected = selectedNames.map { RunSeries.valueOf(it) }
    var cursorSec by remember(data) { mutableStateOf<Double?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("runChart"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                available.forEach { kind ->
                    val isOn = kind in selected
                    val color = seriesColor(kind)
                    FilterChip(
                        selected = isOn,
                        onClick = {
                            selectedNames = when {
                                isOn && selected.size > 1 -> selectedNames - kind.name
                                isOn -> selectedNames
                                // Two at most: the newest replaces the oldest.
                                else -> (selectedNames + kind.name).takeLast(2)
                            }
                        },
                        label = { Text(kind.label) },
                        shape = RoundedCornerShape(20.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = color.copy(alpha = 0.15f),
                            selectedLabelColor = color,
                        ),
                        modifier = Modifier.testTag("runChartChip_${kind.name}"),
                    )
                }
            }

            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    selected.forEach { kind -> LegendDot(kind, zoneStarts) }
                }
                Readout(data, selected, cursorSec)
                SeriesPlot(data, selected, zoneStarts, cursorSec, onCursor = { cursorSec = it })
                summaries.filterKeys { it in selected }.forEach { (kind, summary) ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SummaryRow(kind, summary)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(kind: RunSeries, zoneStarts: List<Float>?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val dot = if (kind == RunSeries.HEART_RATE && zoneStarts != null) {
            Modifier.background(Brush.verticalGradient(ZoneColors.reversed()), CircleShape)
        } else {
            Modifier.background(seriesColor(kind), CircleShape)
        }
        Box(Modifier.size(10.dp).then(dot))
        Text(kind.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Readout(data: RunChartData, selected: List<RunSeries>, cursorSec: Double?) {
    val text = cursorSec?.let { sec ->
        val values = selected.mapNotNull { kind -> data.valueAt(kind, sec)?.let { "${kind.label} ${formatValue(kind, it)}" } }
        (listOf(HeartRateComparison.clock(sec.toLong())) + values).joinToString("  ·  ")
    } ?: "Tap or drag the chart to read values"
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (cursorSec == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("runChartReadout"),
    )
}

@Composable
private fun SummaryRow(kind: RunSeries, summary: SeriesSummary) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}.testTag("runChartSummary_${kind.name}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(seriesColor(kind), CircleShape))
        listOf(summary.averageLabel to summary.average, summary.maxLabel to summary.max).forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
    }
}

/** A value of [kind] as people read it (pace as 5'55"). */
fun formatValue(kind: RunSeries, value: Double): String = when (kind) {
    RunSeries.PACE -> paceLabel(value) + "/km"
    RunSeries.ELEVATION -> "%.0f m".format(value)
    else -> "%.0f ${kind.unit}".format(value)
}

private fun paceLabel(secPerKm: Double): String {
    val total = secPerKm.toLong()
    return "%02d'%02d\"".format(total / 60, total % 60)
}

/** Value range of one axis; pace runs downwards (faster is higher). */
private class Scale(val lo: Double, val hi: Double, val inverted: Boolean) {
    fun fraction(value: Double): Float {
        val t = ((value - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)
        return if (inverted) t else 1 - t
    }

    /** The value at [fraction] of the height from the top. */
    fun valueAt(fraction: Float): Double = if (inverted) lo + fraction * (hi - lo) else hi - fraction * (hi - lo)
}

private fun scaleFor(kinds: List<RunSeries>, data: RunChartData): Scale {
    val values = kinds.flatMap { kind -> data.points(kind).map { it.value } }.sorted()
    // Pace outliers (GPS jumps, walking) would squash the rest: use the 2nd–98th percentile.
    val trim = kinds.any { it == RunSeries.PACE } && values.size >= 50
    var lo = if (trim) values[(values.size * 0.02).toInt()] else values.first()
    var hi = if (trim) values[(values.size * 0.98).toInt()] else values.last()
    val pad = maxOf((hi - lo) * 0.08, 2.0)
    lo -= pad
    hi += pad
    if (kinds.none { it == RunSeries.PACE || it == RunSeries.ELEVATION }) lo = maxOf(0.0, lo)
    return Scale(lo, hi, inverted = kinds.any { it == RunSeries.PACE })
}

@Composable
private fun SeriesPlot(
    data: RunChartData,
    selected: List<RunSeries>,
    zoneStarts: List<Float>?,
    cursorSec: Double?,
    onCursor: (Double) -> Unit,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val leftPad = with(density) { 46.dp.toPx() }
    val rightPad = with(density) { 34.dp.toPx() }
    val topPad = with(density) { 10.dp.toPx() }

    // Series with one unit share a scale; the first selected unit labels the left axis, the other the right.
    val units = selected.map { it.unit }.distinct()
    val scales = units.associateWith { unit -> scaleFor(selected.filter { it.unit == unit }, data) }
    val gridLines = 5

    fun secAt(x: Float, width: Float) = ((x - leftPad) / (width - leftPad - rightPad)).coerceIn(0f, 1f) * data.durationSec

    Canvas(
        Modifier.fillMaxWidth().height(200.dp).testTag("runChartPlot")
            .pointerInput(data) { detectTapGestures { onCursor(secAt(it.x, size.width.toFloat())) } }
            .pointerInput(data) {
                detectHorizontalDragGestures { change, _ -> onCursor(secAt(change.position.x, size.width.toFloat())) }
            },
    ) {
        val plotW = size.width - leftPad - rightPad
        val plotH = size.height - topPad
        fun x(sec: Double) = leftPad + (sec / data.durationSec).toFloat() * plotW
        fun y(scale: Scale, value: Double) = topPad + scale.fraction(value) * plotH
        val paint = android.graphics.Paint().apply {
            color = ink.toArgb()
            textSize = labelStyle.fontSize.toPx()
            isAntiAlias = true
        }

        // Even grid lines, each axis labelled with its own value at that height.
        for (i in 0 until gridLines) {
            val fraction = i / (gridLines - 1f)
            val yy = topPad + fraction * plotH
            drawLine(grid, Offset(leftPad, yy), Offset(size.width - rightPad, yy), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            units.forEachIndexed { index, unit ->
                val kind = selected.first { it.unit == unit }
                val value = scales.getValue(unit).valueAt(fraction)
                val label = if (kind == RunSeries.PACE) paceLabel(value) else "%.0f".format(value)
                paint.textAlign = if (index == 0) android.graphics.Paint.Align.LEFT else android.graphics.Paint.Align.RIGHT
                val labelX = if (index == 0) 0f else size.width
                drawContext.canvas.nativeCanvas.drawText(label, labelX, yy + 4 * density.density, paint)
            }
        }

        // Pace and elevation as filled areas first, then lines on top.
        val order = selected.sortedBy { if (it == RunSeries.PACE || it == RunSeries.ELEVATION) 0 else 1 }
        order.forEach { kind ->
            val scale = scales.getValue(kind.unit)
            val color = seriesColor(kind)
            data.series[kind].orEmpty().forEach { segment ->
                if (kind == RunSeries.PACE || kind == RunSeries.ELEVATION) {
                    drawArea(segment, ::x, { y(scale, it) }, topPad + plotH, color)
                }
                if (kind == RunSeries.HEART_RATE && zoneStarts != null) {
                    drawZoneLine(segment, ::x, { y(scale, it) }, zoneStarts)
                } else {
                    drawSeriesLine(segment, ::x, { y(scale, it) }, color)
                }
            }
        }

        cursorSec?.let { sec ->
            drawLine(ink, Offset(x(sec), topPad), Offset(x(sec), topPad + plotH), 1.dp.toPx())
            selected.forEach { kind ->
                data.valueAt(kind, sec)?.let { value ->
                    drawCircle(seriesColor(kind), 4.dp.toPx(), Offset(x(sec), y(scales.getValue(kind.unit), value)))
                }
            }
        }
    }
    // Time along the bottom: start, thirds, end.
    Row(Modifier.fillMaxWidth().padding(start = 46.dp, end = 34.dp)) {
        listOf(0.0, 1 / 3.0, 2 / 3.0, 1.0).forEachIndexed { index, fraction ->
            Text(
                HeartRateComparison.clock((data.durationSec * fraction).toLong()),
                style = labelStyle,
                color = ink,
                textAlign = when (index) {
                    0 -> TextAlign.Start
                    3 -> TextAlign.End
                    else -> TextAlign.Center
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun DrawScope.drawArea(
    segment: List<SeriesPoint>,
    x: (Double) -> Float,
    y: (Double) -> Float,
    bottom: Float,
    color: Color,
) {
    if (segment.size < 2) return
    val path = Path().apply {
        moveTo(x(segment.first().sec), bottom)
        segment.forEach { lineTo(x(it.sec), y(it.value)) }
        lineTo(x(segment.last().sec), bottom)
        close()
    }
    drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.04f))))
}

private fun DrawScope.drawSeriesLine(segment: List<SeriesPoint>, x: (Double) -> Float, y: (Double) -> Float, color: Color) {
    if (segment.size < 2) return
    val path = Path()
    segment.forEachIndexed { i, point ->
        if (i == 0) path.moveTo(x(point.sec), y(point.value)) else path.lineTo(x(point.sec), y(point.value))
    }
    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Heart rate drawn piece by piece in the colour of its zone. */
private fun DrawScope.drawZoneLine(segment: List<SeriesPoint>, x: (Double) -> Float, y: (Double) -> Float, zoneStarts: List<Float>) {
    segment.zipWithNext { a, b ->
        val zone = zoneStarts.count { (a.value + b.value) / 2 >= it }.coerceIn(0, ZoneColors.lastIndex)
        drawLine(ZoneColors[zone], Offset(x(a.sec), y(a.value)), Offset(x(b.sec), y(b.value)), 2.5.dp.toPx(), cap = StrokeCap.Round)
    }
}

/** Average and max lines for the chart, from the run's own summary where it has one. */
fun runChartSummaries(
    data: RunChartData,
    run: com.healthanalyzer.app.data.RunEntity,
    comparison: HeartRateComparison?,
): Map<RunSeries, SeriesSummary> = buildMap {
    fun pts(kind: RunSeries) = data.points(kind).map { it.value }
    if (RunSeries.PACE in data.series) {
        val average = run.distanceM?.takeIf { it > 0 }?.let { run.durationSec / (it / 1000.0) } ?: pts(RunSeries.PACE).average()
        put(RunSeries.PACE, SeriesSummary("Avg. pace", formatValue(RunSeries.PACE, average), "Max. pace", formatValue(RunSeries.PACE, pts(RunSeries.PACE).min())))
    }
    if (RunSeries.HEART_RATE in data.series) {
        val average = run.meanHeartRate?.toDouble() ?: pts(RunSeries.HEART_RATE).average()
        val max = run.maxHeartRate?.toDouble() ?: pts(RunSeries.HEART_RATE).max()
        put(RunSeries.HEART_RATE, SeriesSummary("Avg. heart rate", formatValue(RunSeries.HEART_RATE, average), "Max. heart rate", formatValue(RunSeries.HEART_RATE, max)))
    }
    if (RunSeries.WATCH_HR in data.series) {
        val average = comparison?.watchMean ?: pts(RunSeries.WATCH_HR).average()
        val max = comparison?.watchMax ?: pts(RunSeries.WATCH_HR).max()
        put(RunSeries.WATCH_HR, SeriesSummary("Avg. watch HR", formatValue(RunSeries.WATCH_HR, average), "Max. watch HR", formatValue(RunSeries.WATCH_HR, max)))
    }
    if (RunSeries.ELEVATION in data.series) {
        val gain = run.altitudeGain?.let { "%.0f m".format(it) } ?: "–"
        put(RunSeries.ELEVATION, SeriesSummary("Elevation gain", gain, "Max. elevation", formatValue(RunSeries.ELEVATION, pts(RunSeries.ELEVATION).max())))
    }
    if (RunSeries.CADENCE in data.series) {
        val average = run.meanCadence?.toDouble() ?: pts(RunSeries.CADENCE).average()
        val max = run.maxCadence?.toDouble() ?: pts(RunSeries.CADENCE).max()
        put(RunSeries.CADENCE, SeriesSummary("Avg. cadence", formatValue(RunSeries.CADENCE, average), "Max. cadence", formatValue(RunSeries.CADENCE, max)))
    }
}
