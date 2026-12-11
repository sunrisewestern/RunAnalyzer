package com.healthanalyzer.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.healthanalyzer.app.assistant.AssistantServerSettings
import com.healthanalyzer.app.assistant.AssistantUploadStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val UPLOADED: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

/**
 * Settings → Data & Integrations: the user's own MCP server, which AI assistants (Claude, Meta
 * Muse and others) read. The app uploads to it with every automatic sync.
 */
@Composable
fun AssistantServerSection(
    settings: AssistantServerSettings,
    status: AssistantUploadStatus,
    uploading: Boolean,
    /** Normalized base address and the token typed (blank = keep the saved one). */
    onSave: (url: String, token: String) -> Unit,
    onDisconnect: () -> Unit,
    onUploadNow: () -> Unit,
) {
    var url by remember(settings.url) { mutableStateOf(settings.url) }
    var token by remember(settings) { mutableStateOf("") }
    val normalized = AssistantServerSettings.normalizeUrl(url)
    val tokenOk = if (token.isBlank()) settings.hasToken else AssistantServerSettings.isValidToken(token)
    val canSave = !uploading && normalized != null && tokenOk && (normalized != settings.url || token.isNotBlank())
    val clipboard = LocalClipboardManager.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Lets AI assistants such as Claude and Meta Muse read your runs, weekly totals, recovery and " +
                "training plan. Deploy the free Run Analyzer server (mcp-server in the app's repository) to your " +
                "own Cloudflare account, then enter its address and access token here. Your data goes only to " +
                "that server, with every automatic sync.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Server address") },
            placeholder = { Text("https://run-analyzer-mcp.you.workers.dev") },
            singleLine = true,
            isError = url.isNotBlank() && normalized == null,
            supportingText = if (url.isNotBlank() && normalized == null) {
                { Text("Use the https:// address of your server") }
            } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            enabled = !uploading,
            modifier = Modifier.fillMaxWidth().testTag("assistant_server_url"),
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text(if (settings.hasToken) "Access token (saved – type to replace)" else "Access token") },
            singleLine = true,
            isError = token.isNotBlank() && !tokenOk,
            supportingText = if (token.isNotBlank() && !tokenOk) {
                { Text("At least 16 characters, no spaces – the same ACCESS_TOKEN as on the server") }
            } else null,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            enabled = !uploading,
            modifier = Modifier.fillMaxWidth().testTag("assistant_server_token"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    normalized?.let { onSave(it, token.trim()) }
                    // Don't keep the secret around in the field once it is saved.
                    token = ""
                },
                enabled = canSave,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("assistant_server_save"),
            ) { Text("Save") }
            if (settings.url.isNotBlank() || settings.hasToken) {
                TextButton(
                    onClick = onDisconnect,
                    enabled = !uploading,
                    modifier = Modifier.testTag("assistant_server_disconnect"),
                ) { Text("Disconnect") }
            }
        }

        if (settings.configured) {
            Text("Address for your AI assistant", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    settings.mcpUrl,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f).testTag("assistant_server_mcp_url"),
                )
                TextButton(onClick = { clipboard.setText(AnnotatedString(settings.mcpUrl)) }) { Text("Copy") }
            }
            Text(
                "Claude (and Claude Duet): Settings → Connectors → Add custom connector, with this address and a " +
                    "request header Authorization: Bearer <your token>. Meta Muse: ask it to build a custom " +
                    "integration for this address, and enter the token when it asks for a key.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        uploading -> "Uploading…"
                        status.finishedEpochMs == 0L -> "Not uploaded yet."
                        else -> "Last upload " +
                            Instant.ofEpochMilli(status.finishedEpochMs).atZone(ZoneId.systemDefault()).format(UPLOADED) +
                            (if (status.ok) " · " else " failed · ") + status.text
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        uploading -> MaterialTheme.colorScheme.primary
                        !status.ok -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f).testTag("assistant_server_status"),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onUploadNow,
                    enabled = !uploading,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("assistant_server_upload"),
                ) { Text("Upload now") }
            }
        }
    }
}
