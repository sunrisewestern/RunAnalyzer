package com.healthanalyzer.app.ui

import android.content.pm.PackageManager
import android.os.Build
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
        // Only Bluetooth is needed; without notifications the phone copy still records, just unseen.
        denied = !result.filterKeys { it in PolarH10.permissions }.values.all { it }
        if (!denied) pending?.invoke()
        pending = null
    }
    fun withBluetooth(action: () -> Unit, alsoNotifications: Boolean = false) {
        val notifications = if (alsoNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }
        val missing = (PolarH10.permissions.toList() + notifications).filter {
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
        onCheck = { withBluetooth(strap::checkStrap) },
        onStopCheck = strap::stopChecking,
        onRecordOnPhoneChange = { on ->
            if (on) withBluetooth({ strap.setRecordOnPhone(true) }, alsoNotifications = true) else strap.setRecordOnPhone(false)
        },
        onForget = strap::forgetStrap,
        onDismiss = { denied = false; strap.dismissMessage() },
    )
}

private fun describe(recording: StrapRecordingEntity): String {
    val minutes = (recording.endEpochMs - recording.startEpochMs) / 60_000
    val copy = if (recording.phoneCopy) " (recorded on the phone)" else ""
    return "Last import: ${PolarH10.formatTime(recording.startEpochMs)}, $minutes min$copy"
}

/** "Also record on this phone": the setting, and the phone copy's live status while it runs. */
@Composable
private fun PhoneCopyOption(state: PolarH10State, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Also record on this phone", style = MaterialTheme.typography.bodyMedium)
            Text(
                "A backup if the strap's memory fails. The phone has to come along on the run. " +
                    "The strap's own recording wins; the phone's fills its gaps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = state.recordOnPhone,
            onCheckedChange = onChange,
            enabled = !state.busy,
            modifier = Modifier.testTag("polarH10PhoneCopy"),
        )
    }
    if (state.phoneStreaming) {
        val minutes = state.phoneReadings / 60
        Text(
            when {
                !state.phoneConnected -> "On the phone: reconnecting to the strap… ($minutes min so far)"
                state.phoneBpm != null -> "On the phone: ${state.phoneBpm} bpm · $minutes min so far"
                else -> "On the phone: connected, waiting for heart rate…"
            },
            style = MaterialTheme.typography.bodySmall,
            color = PulseCoral,
            modifier = Modifier.testTag("polarH10PhoneStatus"),
        )
    }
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
    onCheck: () -> Unit,
    onStopCheck: () -> Unit,
    onRecordOnPhoneChange: (Boolean) -> Unit,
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
            PhoneCopyOption(state, onRecordOnPhoneChange)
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
            }
            if (state.checking) {
                LiveHeartRate(state, onStopCheck)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onCheck,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("polarH10Check"),
                    ) { Text("Check strap") }
                    // Not while a recording runs: its start time is needed to import it.
                    TextButton(
                        onClick = onForget,
                        enabled = !state.busy && state.recordingSinceMs == null && !state.phoneStreaming,
                    ) {
                        Text("Forget", color = MaterialTheme.colorScheme.error)
                    }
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

/** The live reading shown while the strap is being checked. */
@Composable
private fun LiveHeartRate(state: PolarH10State, onStop: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            state.liveBpm?.let { "$it bpm" } ?: "– bpm",
            style = MaterialTheme.typography.headlineSmall,
            color = PulseCoral,
            modifier = Modifier.testTag("polarH10LiveBpm"),
        )
        Text(
            when (state.liveContact) {
                true -> "Good skin contact"
                false -> "No skin contact: moisten the electrodes"
                null -> if (state.liveBpm == null) "Waiting for a reading…" else ""
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag("polarH10Contact"),
        )
        TextButton(onClick = onStop, modifier = Modifier.testTag("polarH10StopCheck")) { Text("Stop") }
    }
}
