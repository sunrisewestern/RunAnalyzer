package com.healthanalyzer.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.ai.TrainingLoad
import com.healthanalyzer.app.data.OtherWorkoutDetails
import com.healthanalyzer.app.data.OtherWorkoutEntity
import com.healthanalyzer.app.data.RunAnalysis
import com.healthanalyzer.app.data.WorkoutDetails
import com.healthanalyzer.app.data.WorkoutDetailsText
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Text of an other workout's row, kept apart from the composable. */
object OtherWorkoutText {
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun localTime(epochMs: Long, zoneOffsetSec: Int?): LocalDateTime = Instant.ofEpochMilli(epochMs)
        .atZone(zoneOffsetSec?.let { ZoneOffset.ofTotalSeconds(it) } ?: ZoneId.systemDefault()).toLocalDateTime()

    fun localStart(w: OtherWorkoutEntity): LocalDateTime = localTime(w.startEpochMs, w.zoneOffsetSec)

    /** "Strength training • Upper Press", as Health Connect shows it; "Other workout" when nothing says more. */
    fun headline(w: OtherWorkoutEntity, details: WorkoutDetails?): String {
        val type = OtherWorkoutDetails.shownType(w, details).takeIf { it !in WorkoutDetails.VAGUE_TYPES }?.let { TrainingLoad.typeName(it) }
        val title = OtherWorkoutDetails.shownTitle(w, details)
        return listOfNotNull(type, title).distinctBy { it.lowercase() }.joinToString(" • ").ifEmpty { "Other workout" }
    }

    /** "17:24–18:26 · 1:02:00 · avg 88 bpm · Lift Tracker". */
    fun facts(w: OtherWorkoutEntity, details: WorkoutDetails?): String = listOfNotNull(
        "${localStart(w).format(TIME)}–${localTime(w.endEpochMs, w.zoneOffsetSec).format(TIME)}",
        RunAnalysis.formatDuration(w.durationSec),
        w.distanceM?.takeIf { it >= 100 }?.let { "%.1f km".format(it / 1000) },
        w.meanHeartRate?.takeIf { it > 0 }?.let { "avg %.0f bpm".format(it) },
        details?.laps?.let { "$it lap${if (it == 1) "" else "s"}" },
        details?.appLabel,
    ).joinToString(" · ")

    /** "5 exercises · 17 sets". */
    fun count(details: WorkoutDetails): String {
        val exercises = details.exerciseList.size
        val sets = details.setCount
        return listOfNotNull(
            "$exercises exercise${if (exercises == 1) "" else "s"}",
            sets.takeIf { it > 0 }?.let { "$it set${if (it == 1) "" else "s"}" },
        ).joinToString(" · ")
    }
}

/**
 * A recorded workout that is not a run (strength, hike, ride) on the Plan screen's day card.
 * With Health Connect detail it shows the title and recording app, and the exercises: names
 * first, every set (weight × reps) after a tap.
 */
@Composable
internal fun OtherWorkoutRow(w: OtherWorkoutEntity, modifier: Modifier = Modifier) {
    val details = remember(w.detailsJson) { OtherWorkoutDetails.of(w) }
    var open by rememberSaveable(w.id) { mutableStateOf(false) }
    val exercises = details?.exerciseList.orEmpty()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.testTag("other_workout_row"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppIcons.Dumbbell(modifier = Modifier.padding(top = 2.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                OtherWorkoutText.headline(w, details),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("other_workout_title"),
            )
            Text(
                OtherWorkoutText.facts(w, details),
                style = MaterialTheme.typography.labelMedium,
                color = muted,
                modifier = Modifier.testTag("other_workout_facts"),
            )
            if (exercises.isNotEmpty()) {
                if (!open) {
                    Text(
                        WorkoutDetailsText.exerciseNames(details!!),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("other_workout_names"),
                    )
                } else {
                    exercises.forEach { e ->
                        Column(Modifier.padding(top = 4.dp).testTag("other_workout_exercise")) {
                            Text(e.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            if (e.setList.isNotEmpty()) {
                                Text(WorkoutDetailsText.allSets(e), style = MaterialTheme.typography.bodySmall, color = muted)
                            }
                        }
                    }
                }
                Text(
                    "${OtherWorkoutText.count(details!!)} · ${if (open) "Hide sets ▴" else "Show sets ▾"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { open = !open }
                        .padding(vertical = 4.dp)
                        .testTag("other_workout_toggle"),
                )
            }
            details?.let { WorkoutDetailsText.otherNotes(it, max = 400) }?.let { notes ->
                Text(notes, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("other_workout_notes"))
            }
        }
    }
}
