package com.healthanalyzer.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.healthanalyzer.app.ai.AiProviderEntity
import com.healthanalyzer.app.ai.PlanProgress
import com.healthanalyzer.app.ai.PlanWorkoutEntity
import com.healthanalyzer.app.ai.PromptRenderer
import com.healthanalyzer.app.ai.WorkoutType
import com.healthanalyzer.app.data.OtherWorkoutEntity
import com.healthanalyzer.app.data.RunAnalysis
import com.healthanalyzer.app.data.RunEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val SHORT_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val RUN_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun distanceText(km: Double): String =
    if (km >= 100) "%.0f".format(Locale.ROOT, km) else "%.1f".format(Locale.ROOT, km).removeSuffix(".0")

/** Text of the selected day's rows, kept apart from the composables. */
object PlanDayText {
    fun badge(status: PlanProgress.Status?): String? = when (status?.state) {
        PlanProgress.State.DONE -> "Done"
        PlanProgress.State.DONE_OTHER_DAY -> "Done ${status.doneOn!!.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"
        PlanProgress.State.MISSED -> "Missed"
        else -> null
    }

    fun countedFor(workout: PlanWorkoutEntity): String =
        "Counts for ${workout.title}, planned ${workout.localDate?.format(SHORT_DAY) ?: workout.date}"

    fun choice(workout: PlanWorkoutEntity): String = "${workout.title} · ${workout.localDate?.format(SHORT_DAY) ?: workout.date}"
}

/**
 * The selected day on the Plan screen: what was planned with its status, what was recorded, and
 * ways to change the plan. [countedFor] are planned workouts of earlier days this day's recordings
 * stood in for; [choices] are planned workouts the athlete can move here when a recording matched none.
 * Without [editable] (a new plan is being written) the plan can't be changed here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanDaySection(
    day: LocalDate,
    today: LocalDate,
    hasPlan: Boolean,
    planned: List<PlanWorkoutEntity>,
    statuses: Map<Long, PlanProgress.Status>,
    runs: List<RunEntity>,
    others: List<OtherWorkoutEntity>,
    countedFor: List<PlanWorkoutEntity>,
    choices: List<PlanWorkoutEntity>,
    onEdit: (PlanWorkoutEntity) -> Unit,
    onMove: (PlanWorkoutEntity) -> Unit,
    onDelete: (PlanWorkoutEntity) -> Unit,
    onMoveHere: (PlanWorkoutEntity) -> Unit,
    onAdd: () -> Unit,
    editable: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (planned.isEmpty() && runs.isEmpty() && others.isEmpty()) {
            Text(
                when {
                    !hasPlan -> "No plan yet. Tap Create plan and your AI coach builds one from your runs, profile and baseline."
                    day.isBefore(today) -> "No run recorded."
                    else -> "Rest day – nothing planned."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        planned.forEach { w ->
            PlannedWorkoutRow(w, statuses[w.id], editable, onEdit = { onEdit(w) }, onMove = { onMove(w) }, onDelete = { onDelete(w) })
        }
        runs.forEach { r -> PlanRunRow(r) }
        others.forEach { w -> OtherWorkoutRow(w) }

        countedFor.forEach { w ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("plan_counted_for_${w.id}").semantics(mergeDescendants = true) {},
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(w.workoutType.color()))
                Text(PlanDayText.countedFor(w), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (editable && choices.isNotEmpty()) {
            Text(
                "Was this one of your planned sessions? Tap one to move it to this day.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { w ->
                    AssistChip(
                        onClick = { onMoveHere(w) },
                        label = { Text(PlanDayText.choice(w)) },
                        leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(w.workoutType.color())) },
                        modifier = Modifier.testTag("plan_move_here_${w.id}"),
                    )
                }
            }
        }
        if (editable && !day.isBefore(today)) {
            TextButton(onClick = onAdd, modifier = Modifier.testTag("plan_add_workout")) { Text("+ Add a workout") }
        }
    }
}

@Composable
private fun PlannedWorkoutRow(
    w: PlanWorkoutEntity,
    status: PlanProgress.Status?,
    editable: Boolean,
    onEdit: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val type = w.workoutType
    val scheme = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("plan_workout_${w.id}")) {
        Box(Modifier.padding(top = 3.dp).width(4.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(type.color()))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(w.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                PlanDayText.badge(status)?.let { label ->
                    val modifier = Modifier.testTag("plan_status_${w.id}").semantics(mergeDescendants = true) {}
                    if (status!!.done) {
                        StatusBadge(label, modifier, containerColor = type.color().copy(alpha = 0.18f), contentColor = scheme.onSurface, dotColor = type.color())
                    } else {
                        StatusBadge(label, modifier)
                    }
                }
            }
            val facts = listOfNotNull(
                type.label,
                w.distanceKm?.let { "${distanceText(it.toDouble())} km" },
                w.durationMin?.let { "$it min" },
            ).joinToString(" · ")
            Text(facts, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            if (w.target.isNotBlank()) Text("Target: ${w.target}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (w.notes.isNotBlank()) Text(w.notes, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            if (editable) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowAction("Edit", scheme.primary, "plan_edit_${w.id}", onEdit)
                    RowAction("Move", scheme.primary, "plan_move_${w.id}", onMove)
                    // Apart from the others, so it isn't hit by mistake (it asks first too).
                    Spacer(Modifier.width(16.dp))
                    RowAction("Remove", scheme.error, "plan_remove_${w.id}", onDelete)
                }
            }
        }
    }
}

@Composable
private fun RowAction(label: String, color: Color, tag: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp).testTag(tag),
    )
}

@Composable
private fun PlanRunRow(r: RunEntity) {
    val dist = (r.distanceM ?: 0f) / 1000.0
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppIcons.Runner(modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(
                "Ran ${"%.2f".format(dist)} km in ${RunAnalysis.formatDuration(r.durationSec)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                listOfNotNull(
                    PromptRenderer.localStart(r).format(RUN_TIME),
                    PromptRenderer.typeLabel(r.exerciseType),
                    if (dist > 0) "${RunAnalysis.formatPace(r.durationSec / dist)}/km" else null,
                    r.meanHeartRate?.let { "%.0f bpm".format(it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Edits a planned workout, or fills in a new one ([initial] with id 0). A planned workout can also
 * be changed with AI ([onAskAi] gets the workout as it stands in the fields): the answer in [ai]
 * fills in the fields, and is kept only when the athlete saves.
 */
@Composable
internal fun PlanWorkoutDialog(
    initial: PlanWorkoutEntity,
    onSave: (PlanWorkoutEntity) -> Unit,
    onDismiss: () -> Unit,
    ai: AiViewModel.WorkoutEditState = AiViewModel.WorkoutEditState(),
    providers: List<AiProviderEntity> = emptyList(),
    defaultProviderId: Long? = null,
    onAskAi: (providerId: Long?, draft: PlanWorkoutEntity, request: String) -> Unit = { _, _, _ -> },
    onStopAi: () -> Unit = {},
) {
    val isNew = initial.id == 0L
    var type by rememberSaveable { mutableStateOf(initial.workoutType) }
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var distance by rememberSaveable { mutableStateOf(initial.distanceKm?.let { distanceText(it.toDouble()) }.orEmpty()) }
    var duration by rememberSaveable { mutableStateOf(initial.durationMin?.toString().orEmpty()) }
    var target by rememberSaveable { mutableStateOf(initial.target) }
    var notes by rememberSaveable { mutableStateOf(initial.notes) }
    // Same bounds as a plan from the model; a huge number would be Infinity and break backups.
    val distanceKm = distance.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && it > 0 && it < 500 }
    val durationMin = duration.trim().toIntOrNull()?.takeIf { it in 1 until 24 * 60 }
    val valid = (distance.isBlank() || distanceKm != null) && (duration.isBlank() || durationMin != null)
    val draft = initial.copy(
        type = type.name,
        title = title.trim().ifEmpty { type.label },
        distanceKm = distanceKm,
        durationMin = durationMin,
        target = target.trim(),
        notes = notes.trim(),
    )

    // Each answer fills in the fields once; after a rotation it must not undo later typing.
    var filledInAt by rememberSaveable { mutableStateOf(0L) }
    var request by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(ai.result) {
        val result = ai.result ?: return@LaunchedEffect
        if (result.atMs == filledInAt) return@LaunchedEffect
        filledInAt = result.atMs
        request = ""
        type = result.workout.workoutType
        title = result.workout.title
        distance = result.workout.distanceKm?.let { distanceText(it.toDouble()) }.orEmpty()
        duration = result.workout.durationMin?.toString().orEmpty()
        target = result.workout.target
        notes = result.workout.notes
    }

    AlertDialog(
        // A tap outside must not throw away a request that is being answered.
        onDismissRequest = { if (!ai.running) onDismiss() },
        title = { Text(if (isNew) "Add a workout" else "Edit workout") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(initial.localDate?.format(SHORT_DAY) ?: initial.date, style = MaterialTheme.typography.labelLarge)
                if (!isNew) {
                    EditWithAiSection(
                        state = ai,
                        providers = providers,
                        defaultProviderId = defaultProviderId,
                        request = request,
                        onRequestChange = { request = it },
                        canAsk = valid,
                        onAsk = { providerId -> onAskAi(providerId, draft, request) },
                        onStop = onStopAi,
                    )
                }
                // The answer replaces every field, so typing waits for it.
                if (!ai.running) {
                    Picker("Type", type, WorkoutType.entries, { it.label }, { type = it })
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        placeholder = { Text(type.label) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("plan_edit_title"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = distance,
                            onValueChange = { distance = it },
                            label = { Text("Distance (km)") },
                            isError = distance.isNotBlank() && distanceKm == null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("plan_edit_distance"),
                        )
                        OutlinedTextField(
                            value = duration,
                            onValueChange = { duration = it },
                            label = { Text("Time (min)") },
                            isError = duration.isNotBlank() && durationMin == null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).testTag("plan_edit_duration"),
                        )
                    }
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = { Text("Target pace / heart rate") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("How to run it") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && !ai.running,
                onClick = { onSave(draft) },
                modifier = Modifier.testTag("plan_edit_save"),
            ) { Text(if (isNew) "Add" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "Edit with AI" in the workout editor: a request in the athlete's words, then what was changed. */
@Composable
private fun EditWithAiSection(
    state: AiViewModel.WorkoutEditState,
    providers: List<AiProviderEntity>,
    defaultProviderId: Long?,
    request: String,
    onRequestChange: (String) -> Unit,
    canAsk: Boolean,
    onAsk: (providerId: Long?) -> Unit,
    onStop: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var providerId by rememberSaveable { mutableStateOf(defaultProviderId) }
    val provider = providers.firstOrNull { it.id == providerId } ?: providers.firstOrNull()
    val scheme = MaterialTheme.colorScheme

    if (!open) {
        OutlinedButton(
            onClick = { open = true },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().testTag("plan_edit_ai"),
        ) { Text("Edit with AI") }
        return
    }
    if (state.running) {
        Text("Your coach is changing the workout…", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        LinearProgressIndicator(Modifier.fillMaxWidth())
        TextButton(onClick = onStop, modifier = Modifier.testTag("plan_edit_ai_stop")) { Text("Stop") }
        return
    }
    state.result?.let {
        MarkdownText(it.summary)
        Text("Check the fields below, then save.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
    state.error?.let {
        Text("Nothing was changed: $it", style = MaterialTheme.typography.bodySmall, color = scheme.error)
    }
    OutlinedTextField(
        value = request,
        onValueChange = onRequestChange,
        label = { Text(if (state.result == null) "What should change?" else "Anything else?") },
        placeholder = { Text("Make it 45 minutes on a treadmill") },
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth().testTag("plan_edit_ai_request"),
    )
    if (providers.size > 1) {
        Picker("AI model", provider, providers, { providerLabel(it) }, { providerId = it.id })
    }
    Button(
        onClick = { onAsk(provider?.id) },
        enabled = canAsk && request.isNotBlank(),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().testTag("plan_edit_ai_send"),
    ) { Text("Ask AI") }
}

/**
 * Picks the day to move [workout] to: two weeks at a time, starting with its own week. When
 * something is planned on the chosen day the two can swap days.
 */
@Composable
internal fun MovePlanWorkoutDialog(
    workout: PlanWorkoutEntity,
    today: LocalDate,
    planByDate: Map<String, List<PlanWorkoutEntity>>,
    onMove: (to: LocalDate, swap: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val from = workout.localDate ?: today
    var startText by rememberSaveable { mutableStateOf(from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()) }
    var targetText by rememberSaveable { mutableStateOf<String?>(null) }
    var swap by rememberSaveable { mutableStateOf(true) }
    val start = LocalDate.parse(startText)
    val target = targetText?.let { LocalDate.parse(it) }
    val atTarget = target?.let { planByDate[it.toString()].orEmpty().filter { w -> w.id != workout.id } }.orEmpty()
    val scheme = MaterialTheme.colorScheme
    val range = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move workout") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${workout.title} · planned ${from.format(SHORT_DAY)}", style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { startText = start.minusWeeks(1).toString() }) { Text("‹", fontSize = 20.sp) }
                    Text(
                        "${start.format(range)} – ${start.plusDays(13).format(range)}",
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { startText = start.plusWeeks(1).toString() }) { Text("›", fontSize = 20.sp) }
                }
                Row {
                    DayOfWeek.entries.forEach { d ->
                        Text(
                            d.getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                for (week in 0 until 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (i in 0 until 7) {
                            val date = start.plusDays((week * 7 + i).toLong())
                            val isFrom = date == from
                            val chosen = date == target
                            val dot = planByDate[date.toString()].orEmpty().firstOrNull { it.id != workout.id }
                            val shape = RoundedCornerShape(8.dp)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(shape)
                                    .background(if (chosen) scheme.primary else Color.Transparent)
                                    .then(if (isFrom) Modifier.border(1.dp, scheme.outline, shape) else Modifier)
                                    .clickable(enabled = !isFrom) { targetText = date.toString() }
                                    .padding(vertical = 6.dp)
                                    .testTag("move_day_$date"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    date.dayOfMonth.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (date == today || chosen) FontWeight.Bold else FontWeight.Normal,
                                    color = when {
                                        chosen -> scheme.onPrimary
                                        isFrom -> scheme.onSurfaceVariant
                                        else -> scheme.onSurface
                                    },
                                )
                                Box(Modifier.size(6.dp).clip(CircleShape).background(dot?.workoutType?.color() ?: Color.Transparent))
                            }
                        }
                    }
                }
                if (target != null) {
                    Text("To ${target.format(SHORT_DAY)}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
                if (atTarget.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { swap = !swap }.testTag("move_swap"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = swap, onCheckedChange = { swap = it })
                        Text(
                            "Swap: move ${atTarget.joinToString(" and ") { it.title }} to ${from.format(SHORT_DAY)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = target != null,
                onClick = { target?.let { onMove(it, swap && atTarget.isNotEmpty()) } },
                modifier = Modifier.testTag("move_confirm"),
            ) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
