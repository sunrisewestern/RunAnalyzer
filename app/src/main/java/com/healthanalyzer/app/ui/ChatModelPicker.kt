package com.healthanalyzer.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.ai.AiProviderEntity
import com.healthanalyzer.app.ai.ModelListSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val FETCHED = DateTimeFormatter.ofPattern("MMM d, HH:mm")

/**
 * Picks the provider and model the chat replies with. [currentModel] is the model ID set for
 * [currentProviderId] (blank = the provider's own). Opening it, or switching provider, asks
 * [onFetchModels] for that provider's list; [providerModels] carries the list, its loading and
 * error state. Tapping a model calls [onPick] (model "" = the provider's own model).
 */
@Composable
fun ChatModelPicker(
    providers: List<AiProviderEntity>,
    currentProviderId: Long?,
    currentModel: String,
    providerModels: Map<Long, ProviderModels>,
    onFetchModels: (providerId: Long) -> Unit,
    onRefreshModels: (providerId: Long) -> Unit,
    onPick: (providerId: Long, model: String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (providers.isEmpty()) return
    var chosenProviderId by remember { mutableStateOf(currentProviderId) }
    // Always a listed provider, even if the chosen one was deleted while this is open.
    val provider = providers.firstOrNull { it.id == chosenProviderId } ?: providers.first()
    val providerId = provider.id
    var query by remember(providerId) { mutableStateOf("") }
    LaunchedEffect(providerId) { onFetchModels(providerId) }

    val listed = providerModels[providerId] ?: ProviderModels(loading = true)
    // The model this chat uses on the provider shown; a custom ID missing from the list is still offered.
    val chosen = if (providerId == currentProviderId) currentModel.trim() else ""
    val models = (if (chosen.isNotEmpty() && chosen !in listed.models) listOf(chosen) else emptyList()) + listed.models
    val filter = query.trim()
    val shown = (if (filter.isEmpty()) models else models.filter { it.contains(filter, ignoreCase = true) }).distinct()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("chat_model_picker"),
        title = { Text("Chat model") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker(
                    label = "Provider",
                    selected = provider,
                    options = providers,
                    display = { it.name },
                    onSelect = { chosenProviderId = it.id },
                    modifier = Modifier.testTag("chat_picker_provider"),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (listed.loading) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("chat_models_loading")) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text(
                                    "Loading models from ${provider.name}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        } else {
                            Text(
                                sourceText(listed, provider.name),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("chat_models_source"),
                            )
                        }
                    }
                    TextButton(
                        onClick = { onRefreshModels(providerId) },
                        enabled = !listed.loading,
                        modifier = Modifier.testTag("chat_models_refresh"),
                    ) { Text("Refresh") }
                }
                Text(
                    "Used from your next message, and for new chats (Settings → Models per task → Chat).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                listed.error?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("chat_models_error"),
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter, or type a model ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("chat_model_filter"),
                )
                LazyColumn(Modifier.heightIn(max = 320.dp).testTag("chat_model_list")) {
                    item(key = "default") {
                        ModelRow(
                            title = "Provider's model",
                            subtitle = provider.model.ifBlank { "as set in Settings" },
                            selected = providerId == currentProviderId && chosen.isEmpty(),
                            tag = "chat_model_default",
                            onClick = { onPick(providerId, "") },
                        )
                    }
                    if (filter.isNotEmpty() && models.none { it == filter }) {
                        item(key = "custom") {
                            ModelRow(
                                title = "Use \"$filter\"",
                                subtitle = "Model ID not in the list",
                                selected = false,
                                tag = "chat_model_custom",
                                onClick = { onPick(providerId, filter) },
                            )
                        }
                    }
                    items(shown, key = { "model:$it" }) { id ->
                        ModelRow(
                            title = id,
                            subtitle = null,
                            selected = id == chosen,
                            tag = "chat_model_row_$id",
                            onClick = { onPick(providerId, id) },
                        )
                    }
                    if (shown.isEmpty() && !listed.loading) {
                        item(key = "empty") {
                            Text(
                                if (filter.isEmpty()) "No models to show." else "No listed model matches.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun sourceText(listed: ProviderModels, providerName: String): String {
    val count = listed.models.size
    val models = if (count == 1) "1 model" else "$count models"
    val fetched = listed.fetchedAtMs?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(FETCHED) }
    return when (listed.source) {
        ModelListSource.LIVE -> "$models from $providerName"
        ModelListSource.CACHED -> "Saved list: $models" + (fetched?.let { ", fetched $it" } ?: "")
        ModelListSource.BUILT_IN -> "Built-in list: $models"
    }
}

@Composable
private fun ModelRow(title: String, subtitle: String?, selected: Boolean, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent,
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics { this.selected = selected },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
