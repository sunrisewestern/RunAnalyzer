package com.healthanalyzer.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.data.HeartRateComparison
import com.healthanalyzer.app.data.RunChartData
import com.healthanalyzer.app.data.RunSeries
import com.healthanalyzer.app.data.SeriesPoint
import com.healthanalyzer.app.ui.theme.AiPurple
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

private val ElevationColor = Color(0xFF5DB82A)
private val CadenceColor = Color(0xFFE356E8)

private fun seriesColor(kind: RunSeries): Color = when (kind) {
    RunSeries.PACE -> RunnerTealDark
    RunSeries.HEART_RATE -> PulseCoral
    RunSeries.WATCH_HR -> AiPurple
    RunSeries.ELEVATION -> ElevationColor
    RunSeries.CADENCE -> CadenceColor
}

/** Axis columns left of the plot and right of it, outermost first on the left, innermost first on the right. */
private val LeftUnits = listOf(RunSeries.PACE.unit, RunSeries.ELEVATION.unit)
private val RightUnits = listOf(RunSeries.CADENCE.unit, RunSeries.HEART_RATE.unit)

/** Drawn first to last: filled areas behind, heart rate on top. */
private val DrawOrder = listOf(RunSeries.ELEVATION, RunSeries.PACE, RunSeries.CADENCE, RunSeries.WATCH_HR, RunSeries.HEART_RATE)

/** One line under the chart: a series' average and best (or highest) value. */
data class SeriesSummary(val averageLabel: String, val average: String, val maxLabel: String, val max: String)

/**
 * Run detail chart: any number of series at once, picked with the chips (all but the watch's
 * heart rate to start with). Each unit has its own scale and a labelled axis column: pace and
 * elevation on the left, cadence and heart rate on the right. Heart rate is coloured by zone when
 * [zoneStarts] (bpm where zones 2–5 begin) is known. Tap or drag to read values.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RunChartCard(
    data: RunChartData,
    zoneStarts: List<Float>?,
    summaries: Map<RunSeries, SeriesSummary>,
    initial: List<RunSeries> = RunSeries.entries - RunSeries.WATCH_HR,
) {
    val available = data.available
    if (available.isEmpty()) return
    var selectedNames by rememberSaveable(data) {
        mutableStateOf(initial.filter { it in available }.ifEmpty { available.take(1) }.map { it.name })
    }
    // A restored choice can name series this run no longer has.
    val selected = available.filter { it.name in selectedNames }.ifEmpty { available.take(1) }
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
                            // From what is shown, so a restored choice naming other series doesn't linger.
                            val shown = selected.map { it.name }
                            selectedNames = when {
                                !isOn -> shown + kind.name
                                // The last one stays: the chart always shows something.
                                selected.size > 1 -> shown - kind.name
                                else -> shown
                            }
                        },
                        label = { Text(kind.label) },
                        leadingIcon = if (isOn) {
                            { CheckDot(color) }
                        } else {
                            null
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = color.copy(alpha = 0.15f),
                            selectedLabelColor = color,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isOn,
                            selectedBorderColor = color,
                            selectedBorderWidth = 1.5.dp,
                        ),
                        modifier = Modifier.testTag("runChartChip_${kind.name}"),
                    )
                }
            }

            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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

/** A filled circle with a white tick: the mark on a selected chip. */
@Composable
private fun CheckDot(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        drawCircle(color)
        val tick = Path().apply {
            moveTo(size.width * 0.28f, size.height * 0.52f)
            lineTo(size.width * 0.44f, size.height * 0.68f)
            lineTo(size.width * 0.73f, size.height * 0.36f)
        }
        drawPath(tick, Color.White, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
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
    if (values.isEmpty()) return Scale(0.0, 1.0, inverted = false)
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

/** One unit's labels beside the plot: its unit on top, then its value at each grid line. */
private class AxisColumn(val unit: String, val onLeft: Boolean, val labels: List<String>, val width: Float, val offset: Float)

/**
 * The axis columns for [units] (one scale each), laid out from the plot's outer edges: left ones
 * from x = 0, right ones ending at the right edge. Also returns the space each side takes.
 */
private fun axisColumns(
    units: List<String>,
    scales: Map<String, Scale>,
    gridLines: Int,
    paint: android.graphics.Paint,
    gapPx: Float,
): Triple<List<AxisColumn>, Float, Float> {
    fun labelsFor(unit: String) = (0 until gridLines).map { i ->
        val value = scales.getValue(unit).valueAt(i / (gridLines - 1f))
        if (unit == RunSeries.PACE.unit) paceLabel(value) else "%.0f".format(value)
    }
    fun widthOf(unit: String, labels: List<String>) = (labels + unit).maxOf { paint.measureText(it) }

    val columns = mutableListOf<AxisColumn>()
    var left = 0f
    LeftUnits.filter { it in units }.forEach { unit ->
        val labels = labelsFor(unit)
        val width = widthOf(unit, labels)
        columns += AxisColumn(unit, onLeft = true, labels = labels, width = width, offset = left)
        left += width + gapPx
    }
    // Right columns: offset counts from the plot's right edge to the column's right edge.
    val right = RightUnits.filter { it in units }.reversed().fold(0f) { used, unit ->
        val labels = labelsFor(unit)
        val width = widthOf(unit, labels)
        columns += AxisColumn(unit, onLeft = false, labels = labels, width = width, offset = used)
        used + width + gapPx
    }
    return Triple(columns, maxOf(left, gapPx), maxOf(right, gapPx))
}

/**
 * The axis columns that fit [widthPx]: every unit's, or when they would take more than
 * [MAX_AXIS_SHARE] of the width, only the outermost on each side, or none.
 */
private fun fittingAxisColumns(
    units: List<String>,
    scales: Map<String, Scale>,
    gridLines: Int,
    paint: android.graphics.Paint,
    gapPx: Float,
    widthPx: Float,
): Triple<List<AxisColumn>, Float, Float> {
    val outermost = listOfNotNull(LeftUnits.firstOrNull { it in units }, RightUnits.lastOrNull { it in units })
    return listOf(units, outermost, emptyList())
        .map { shown -> axisColumns(shown, scales, gridLines, paint, gapPx) }
        .firstOrNull { (_, left, right) -> left + right <= widthPx * MAX_AXIS_SHARE }
        ?: Triple(emptyList(), gapPx, gapPx)
}

/** Most of the chart's width the axis columns may take; the rest is for the plot. */
private const val MAX_AXIS_SHARE = 0.45f

@Composable
private fun SeriesPlot(
    data: RunChartData,
    selected: List<RunSeries>,
    zoneStarts: List<Float>?,
    cursorSec: Double?,
    onCursor: (Double) -> Unit,
) {
    // The width is known before the first frame, so the axis columns don't appear a frame late.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth.toFloat()
        Column { SeriesPlotContent(data, selected, zoneStarts, cursorSec, onCursor, widthPx) }
    }
}

@Composable
private fun SeriesPlotContent(
    data: RunChartData,
    selected: List<RunSeries>,
    zoneStarts: List<Float>?,
    cursorSec: Double?,
    onCursor: (Double) -> Unit,
    widthPx: Float,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val textSizePx = with(density) { labelStyle.fontSize.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }
    val gridLines = 6

    // Series with one unit share a scale; each unit gets its own axis column where there is room.
    val units = selected.map { it.unit }.distinct()
    val scales = remember(data, selected) { units.associateWith { unit -> scaleFor(selected.filter { it.unit == unit }, data) } }
    val paint = remember(textSizePx, ink) {
        android.graphics.Paint().apply {
            color = ink.toArgb()
            textSize = textSizePx
            isAntiAlias = true
        }
    }
    val (columns, leftPad, rightPad) = remember(scales, paint, gapPx, widthPx) {
        fittingAxisColumns(units, scales, gridLines, paint, gapPx, widthPx)
    }
    // Unit names above the top grid line, with room for that line's labels.
    val headerPx = textSizePx * 2.6f
    val labelLift = textSizePx * 0.35f
    val axisDescription = buildString {
        append("Run chart of ${selected.joinToString(", ") { it.label }}")
        columns.filter { it.onLeft }.takeIf { it.isNotEmpty() }?.let { left -> append("; left axis ${left.joinToString(", ") { it.unit }}") }
        columns.filter { !it.onLeft }.takeIf { it.isNotEmpty() }?.let { right ->
            append("; right axis ${right.reversed().joinToString(", ") { it.unit }}")
        }
    }

    fun secAt(x: Float, width: Float): Double {
        val plotWidth = width - leftPad - rightPad
        if (plotWidth <= 0f) return 0.0
        return ((x - leftPad) / plotWidth).coerceIn(0f, 1f) * data.durationSec
    }

    Canvas(
        Modifier.fillMaxWidth().height(260.dp).testTag("runChartPlot")
            .semantics { contentDescription = axisDescription }
            .pointerInput(data, leftPad, rightPad) { detectTapGestures { onCursor(secAt(it.x, size.width.toFloat())) } }
            .pointerInput(data, leftPad, rightPad) {
                detectHorizontalDragGestures { change, _ -> onCursor(secAt(change.position.x, size.width.toFloat())) }
            },
    ) {
        val topPad = headerPx
        val plotW = size.width - leftPad - rightPad
        // A little room below, so the bottom line and dots aren't cut off.
        val plotH = size.height - topPad - 3.dp.toPx()
        if (plotW <= 0f || plotH <= 0f) return@Canvas
        fun x(sec: Double) = leftPad + (sec / data.durationSec).toFloat() * plotW
        fun y(scale: Scale, value: Double) = topPad + scale.fraction(value) * plotH
        val native = drawContext.canvas.nativeCanvas

        // Each column: its unit on top, then its own value at every grid line.
        columns.forEach { column ->
            paint.textAlign = if (column.onLeft) android.graphics.Paint.Align.LEFT else android.graphics.Paint.Align.RIGHT
            val labelX = if (column.onLeft) column.offset else size.width - column.offset
            native.drawText(column.unit, labelX, textSizePx, paint)
            column.labels.forEachIndexed { i, label ->
                val yy = topPad + i / (gridLines - 1f) * plotH
                // Above the line, so the bottom one stays inside the chart.
                native.drawText(label, labelX, yy - labelLift, paint)
            }
        }
        for (i in 0 until gridLines) {
            val yy = topPad + i / (gridLines - 1f) * plotH
            drawLine(grid, Offset(leftPad, yy), Offset(size.width - rightPad, yy), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }

        // Series stay inside the plot, clear of the axis columns.
        clipRect(left = leftPad, top = topPad - 4.dp.toPx(), right = size.width - rightPad, bottom = size.height) {
            DrawOrder.filter { it in selected }.forEach { kind ->
                val scale = scales.getValue(kind.unit)
                val color = seriesColor(kind)
                data.series[kind].orEmpty().forEach { segment ->
                    when {
                        kind == RunSeries.PACE || kind == RunSeries.ELEVATION -> {
                            drawArea(segment, ::x, { y(scale, it) }, topPad + plotH, color)
                            // Thinner than heart rate, which is drawn over them.
                            drawSeriesLine(segment, ::x, { y(scale, it) }, color, width = 1.5.dp)
                        }
                        kind == RunSeries.CADENCE -> drawDots(segment, ::x, { y(scale, it) }, color)
                        kind == RunSeries.HEART_RATE && zoneStarts != null -> drawZoneLine(segment, ::x, { y(scale, it) }, zoneStarts)
                        else -> drawSeriesLine(segment, ::x, { y(scale, it) }, color)
                    }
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
    Row(Modifier.fillMaxWidth().padding(start = with(density) { leftPad.toDp() }, end = with(density) { rightPad.toDp() })) {
        listOf(0.0, 1 / 3.0, 2 / 3.0, 1.0).forEachIndexed { index, fraction ->
            Text(
                HeartRateComparison.clock((data.durationSec * fraction).toLong()),
                style = labelStyle,
                color = ink,
                maxLines = 1,
                softWrap = false,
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

/** Cadence as Samsung Health draws it: a dot per point. */
private fun DrawScope.drawDots(segment: List<SeriesPoint>, x: (Double) -> Float, y: (Double) -> Float, color: Color) {
    drawPoints(segment.map { Offset(x(it.sec), y(it.value)) }, PointMode.Points, color, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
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

private fun DrawScope.drawSeriesLine(
    segment: List<SeriesPoint>,
    x: (Double) -> Float,
    y: (Double) -> Float,
    color: Color,
    width: Dp = 2.dp,
) {
    if (segment.size < 2) return
    val path = Path()
    segment.forEachIndexed { i, point ->
        if (i == 0) path.moveTo(x(point.sec), y(point.value)) else path.lineTo(x(point.sec), y(point.value))
    }
    drawPath(path, color, style = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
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
