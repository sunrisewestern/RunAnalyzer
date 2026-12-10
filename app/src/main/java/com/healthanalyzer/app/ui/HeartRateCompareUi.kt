package com.healthanalyzer.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.data.HeartRateComparison
import com.healthanalyzer.app.ui.theme.AiPurple
import com.healthanalyzer.app.ui.theme.PulseCoral
import kotlin.math.abs

/**
 * Run detail: how the chest strap's heart rate compares with the watch's, for runs merged from a
 * strap. The run chart's Heart rate and Watch HR chips show both over time.
 */
@Composable
fun HeartRateCompareCard(comparison: HeartRateComparison, strapName: String, watchName: String) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("hrCompareCard"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Strap vs Watch Heart Rate", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "$strapName chest strap vs ${watchName.removePrefix("the ")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CompareRow("Average", comparison.strapMean, comparison.watchMean, "hrCompareAverage")
            CompareRow("Max", comparison.strapMax, comparison.watchMax, "hrCompareMax")
            Text(
                "Watch ${signed(comparison.meanDiff)} bpm on average · typically ${"%.0f".format(comparison.meanAbsDiff)} bpm apart · " +
                    "within ±${HeartRateComparison.CLOSE_BPM} bpm ${"%.0f".format(comparison.withinClose * 100)}% of the time",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("hrCompareAgreement"),
            )
            Text(
                "To see both over time, pick Heart rate and Watch HR in the chart above.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CompareRow(label: String, strap: Double, watch: Double, tag: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("Strap ${"%.0f".format(strap)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PulseCoral)
        Text("  ·  ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Watch ${"%.0f".format(watch)} bpm", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = AiPurple)
    }
}

private fun signed(value: Double) = (if (value >= 0) "+" else "−") + "%.1f".format(abs(value))
