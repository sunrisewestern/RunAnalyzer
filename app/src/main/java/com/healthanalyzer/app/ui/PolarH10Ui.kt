package com.healthanalyzer.app.ui

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.healthanalyzer.app.HealthAnalyzerApp
import com.healthanalyzer.app.data.StrapRecordingEntity
import com.healthanalyzer.app.polar.PolarH10
import com.healthanalyzer.app.polar.PolarH10State
import com.healthanalyzer.app.ui.theme.PulseCoral

/** Settings → Data & Integrations: the Polar H10 card, wired to the app's [PolarH10]. */
@Composable
fun PolarH10Card() {
    val context = LocalContext.current
    val app = context.applicationContext as HealthAnalyzerApp
    val strap = app.polarH10
    val state by strap.state.collectAsState()
    val latest by remember { app.repository.observeLatestStrapRecording() }.collectAsState(initial = null)
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        denied = !result.values.all { it }
        if (!denied) pending?.invoke()
        pending = null
    }
    fun withBluetooth(action: () -> Unit) {
        val missing = PolarH10.permissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            denied = false
            action()
        } else {
            pending = action
            launcher.launch(missing.toTypedArray())
        }
    }

    PolarH10Section(
        state = state,
        lastImport = latest?.let(::describe),
        bluetoothDenied = denied,
        onFind = { withBluetooth(strap::findStrap) },
        onStart = { withBluetooth(strap::startRecording) },
        onStopImport = { withBluetooth(strap::stopAndImport) },
        onForget = strap::forgetStrap,
        onDismiss = { denied = false; strap.dismissMessage() },
    )
}

private fun describe(recording: StrapRecordingEntity): String {
    val minutes = (recording.endEpochMs - recording.startEpochMs) / 60_000
    return "Last import: ${PolarH10.formatTime(recording.startEpochMs)}, $minutes min"
}

/** The Polar H10 card's content; stateless so it can be tested with any [state]. */
@Composable
fun PolarH10Section(
    state: PolarH10State,
    lastImport: String?,
    bluetoothDenied: Boolean,
    onFind: () -> Unit,
    onStart: () -> Unit,
    onStopImport: () -> Unit,
    onForget: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Use the strap's heart rate for runs you record on your watch. Start a recording here before you " +
                "run (the phone can stay home), then stop and import it afterwards. Runs it covers get the " +
                "strap's heart rate; pace, GPS and everything else stay from the watch.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.deviceId == null) {
            Button(
                onClick = onFind,
                enabled = !state.busy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("polarH10Find"),
            ) { Text("Find my strap") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge(
                    text = state.deviceName ?: "Polar H10",
                    containerColor = PulseCoral.copy(alpha = 0.15f),
                    contentColor = PulseCoral,
                    dotColor = PulseCoral,
                )
                state.batteryPercent?.let {
                    Text("Battery $it%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                state.recordingSinceMs?.let { "Recording since ${PolarH10.formatTime(it)}" } ?: "Not recording",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("polarH10Status"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.recordingSinceMs == null) {
                    Button(
                        onClick = onStart,
                        enabled = !state.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("polarH10Start"),
                    ) { Text("Start recording") }
                    TextButton(
                        onClick = onStopImport,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("polarH10Import"),
                    ) { Text("Import") }
                } else {
                    Button(
                        onClick = onStopImport,
                        enabled = !state.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("polarH10StopImport"),
                    ) { Text("Stop & import") }
                }
                TextButton(onClick = onForget, enabled = !state.busy) {
                    Text("Forget", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        lastImport?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.progress?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        val message = if (bluetoothDenied) "Polar H10: Bluetooth permission is needed to talk to the strap." else state.message
        message?.let { text ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f).testTag("polarH10Message"),
                )
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
    }
}
