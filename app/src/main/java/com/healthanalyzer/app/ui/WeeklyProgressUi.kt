package com.healthanalyzer.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.data.RunAnalysis
import com.healthanalyzer.app.data.WeekTotals
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.max

/** What the weekly progression chart plots. Only distance has a planned value. */
enum class WeeklyMetric(val label: String, val perWeek: String) {
    DISTANCE("Distance", "Distance per week in km"),
    TIME("Time", "Time per week in hours"),
    RUNS("Runs", "Runs per week"),
}

private val WEEK_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")

private fun WeekTotals.value(metric: WeeklyMetric): Double = when (metric) {
    WeeklyMetric.DISTANCE -> distanceKm
    WeeklyMetric.TIME -> durationSec / 3600.0
    WeeklyMetric.RUNS -> runs.toDouble()
}

private fun kmText(v: Double): String = "%.1f".format(v).removeSuffix(".0")

private fun hoursText(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

/** The selected week in words, e.g. "Week of 7 Dec · 12.5 of 20 km planned · 2 runs · 1h 15m · 6'00"/km · 148 bpm". */
internal fun weekReadout(week: WeekTotals, today: LocalDate): String = buildList {
    val thisWeek = !today.isBefore(week.weekStart) && today.isBefore(week.weekStart.plusWeeks(1))
    add(if (thisWeek) "This week" else "Week of ${week.weekStart.format(WEEK_LABEL)}")
    add(week.plannedKm?.let { "${kmText(week.distanceKm)} of ${kmText(it)} km planned" } ?: "${kmText(week.distanceKm)} km")
    add(if (week.runs == 1) "1 run" else "${week.runs} runs")
    if (week.durationSec > 0) add(hoursText(week.durationSec))
    week.avgPaceSecPerKm?.let { add(RunAnalysis.formatPace(it) + "/km") }
    week.avgHeartRate?.let { add("%.0f bpm".format(it)) }
}.joinToString(" · ")

/**
 * Weekly progression: one bar per week of what was run, with the plan's distance drawn as a
 * dashed outline behind it. Tap or drag across the plot to read a week; the current week is
 * shown first.
 */
@Composable
fun WeeklyProgressCard(weeks: List<WeekTotals>, today: LocalDate, modifier: Modifier = Modifier) {
    var metricName by rememberSaveable { mutableStateOf(WeeklyMetric.DISTANCE.name) }
    val metric = WeeklyMetric.valueOf(metricName)
    val currentIndex = weeks.indexOfLast { !it.weekStart.isAfter(today) }.takeIf { it >= 0 } ?: weeks.lastIndex
    var selected by remember(weeks) { mutableStateOf<Int?>(null) }
    val shown = (selected ?: currentIndex).takeIf { it in weeks.indices }
    val pastWeeks = weeks.filter { !it.weekStart.isAfter(today) }
    val empty = pastWeeks.none { it.runs > 0 } && weeks.none { it.plannedKm != null }
    val hasPlan = weeks.any { it.plannedKm != null }

    Card(
        modifier = modifier.fillMaxWidth().testTag("weeklyProgress"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Weekly progress", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                if (hasPlan) "Done vs planned per week, last ${pastWeeks.size} weeks and the plan ahead"
                else "Last ${pastWeeks.size} weeks, Monday to Sunday",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (empty) {
                Text(
                    "No runs in the last ${pastWeeks.size} weeks yet. Your weekly distance shows here once runs are synced, " +
                        "next to the planned distance when you have a plan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp).testTag("weeklyProgressEmpty"),
                )
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WeeklyMetric.entries.forEach { m ->
                    FilterChip(
                        selected = m == metric,
                        onClick = { metricName = m.name },
                        label = { Text(m.label) },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.testTag("weeklyChip_${m.name}"),
                    )
                }
            }
            shown?.let { i ->
                Text(
                    weekReadout(weeks[i], today),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("weeklyProgressReadout"),
                )
            }
            if (hasPlan && metric == WeeklyMetric.DISTANCE) Legend()
            WeeklyBars(weeks, metric, today, shown, onSelect = { selected = it })
        }
    }
}

@Composable
private fun Legend() {
    val scheme = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(scheme.primary))
            Text("Done", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).border(1.dp, scheme.onSurfaceVariant, RoundedCornerShape(2.dp)))
            Text("Planned", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WeeklyBars(
    weeks: List<WeekTotals>,
    metric: WeeklyMetric,
    today: LocalDate,
    selected: Int?,
    onSelect: (Int) -> Unit,
) {
    val series = MaterialTheme.colorScheme.primary
    val plannedInk = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current

    val values = weeks.map { it.value(metric) }
    val planned = weeks.map { if (metric == WeeklyMetric.DISTANCE) it.plannedKm else null }
    val top = max(values.maxOrNull() ?: 0.0, planned.maxOf { it ?: 0.0 }).takeIf { it > 0 } ?: 1.0
    val steps = if (metric == WeeklyMetric.RUNS) listOf(1.0, 2.0, 5.0, 10.0) else null
    val ticks = niceTicks(0.0, top, 4, steps)
    val hi = max(top, ticks.last())
    val axisFormat: (Double) -> String = { "%.0f".format(it) }

    val leftPad = with(density) { 32.dp.toPx() }
    val bottomPad = with(density) { 4.dp.toPx() }

    fun indexAt(x: Float, width: Float): Int =
        ((x - leftPad) / (width - leftPad) * weeks.size).toInt().coerceIn(0, weeks.lastIndex)

    val description = "${metric.perWeek}, ${weeks.size} weeks: " +
        weeks.joinToString(", ") { week ->
            val plan = if (metric == WeeklyMetric.DISTANCE) week.plannedKm?.let { " of ${kmText(it)} planned" }.orEmpty() else ""
            "${week.weekStart.format(WEEK_LABEL)} ${kmText(week.value(metric))}$plan"
        }

    Column {
        Canvas(
            Modifier.fillMaxWidth().height(150.dp)
                .testTag("weeklyProgressChart")
                .semantics { contentDescription = description }
                .pointerInput(weeks) {
                    detectTapGestures { onSelect(indexAt(it.x, size.width.toFloat())) }
                }
                .pointerInput(weeks) {
                    detectHorizontalDragGestures { change, _ -> onSelect(indexAt(change.position.x, size.width.toFloat())) }
                },
        ) {
            val plotW = size.width - leftPad
            val plotH = size.height - bottomPad
            fun y(v: Double) = plotH * (1 - (v / hi).toFloat().coerceIn(0f, 1f))

            // Recessive grid with value labels on the left.
            val paint = android.graphics.Paint().apply {
                color = ink.toArgb()
                textSize = labelStyle.fontSize.toPx()
                isAntiAlias = true
            }
            ticks.forEach { t ->
                val yy = y(t)
                drawLine(
                    grid, Offset(leftPad, yy), Offset(size.width, yy), strokeWidth = 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                )
                drawContext.canvas.nativeCanvas.drawText(axisFormat(t), 0f, yy + 4 * density.density, paint)
            }

            val slot = plotW / weeks.size
            val gap = minOf(6.dp.toPx(), slot * 0.3f)
            val w = (slot - gap).coerceAtLeast(2f)
            val r = minOf(4.dp.toPx(), w / 2)
            weeks.forEachIndexed { i, week ->
                val x = leftPad + i * slot + gap / 2
                val dim = selected != null && selected != i
                val future = week.weekStart.isAfter(today)

                planned[i]?.takeIf { it > 0 }?.let { plan ->
                    val pTop = y(plan)
                    drawRoundRect(
                        plannedInk.copy(alpha = if (dim) 0.35f else 0.8f),
                        Offset(x, pTop), Size(w, plotH - pTop), CornerRadius(r, r),
                        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))),
                    )
                }
                val bTop = y(values[i])
                val h = plotH - bTop
                if (h > 0f && !future) {
                    val color = if (dim) series.copy(alpha = 0.35f) else series
                    // Rounded data end, square at the baseline.
                    drawRoundRect(color, Offset(x, bTop), Size(w, h), CornerRadius(r, r))
                    if (h > r) drawRect(color, Offset(x, bTop + r), Size(w, h - r))
                }
                if (selected == i) {
                    drawLine(grid, Offset(x + w / 2, 0f), Offset(x + w / 2, plotH), strokeWidth = 1.dp.toPx())
                }
            }
            drawLine(grid, Offset(leftPad, plotH), Offset(size.width, plotH), strokeWidth = 1.dp.toPx())
        }
        Row(Modifier.fillMaxWidth().padding(start = 32.dp, top = 4.dp)) {
            Text(weeks.first().weekStart.format(WEEK_LABEL), style = labelStyle, color = ink, modifier = Modifier.weight(1f))
            if (weeks.size > 1) Text(weeks.last().weekStart.format(WEEK_LABEL), style = labelStyle, color = ink)
        }
    }
}
