package com.healthanalyzer.app.polar

import android.Manifest
import android.content.Context
import android.os.Build
import com.healthanalyzer.app.data.RunRepository
import com.healthanalyzer.app.data.StrapRecordingEntity
import com.polar.androidcommunications.api.ble.model.DisInfo
import com.polar.sdk.api.PolarBleApi
import com.polar.sdk.api.PolarBleApiCallback
import com.polar.sdk.api.PolarBleApiDefaultImpl
import com.polar.sdk.api.PolarH10OfflineExerciseApi
import com.polar.sdk.api.model.PolarDeviceInfo
import com.polar.sdk.api.model.PolarHealthThermometerData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

/** What the Polar H10 section shows. */
data class PolarH10State(
    /** Strap the app talks to; null until one is found. */
    val deviceId: String? = null,
    val deviceName: String? = null,
    /** When the app started the recording now on the strap; null when none is known to be running. */
    val recordingSinceMs: Long? = null,
    val busy: Boolean = false,
    val progress: String? = null,
    val message: String? = null,
    val batteryPercent: Int? = null,
)

/**
 * Records heart rate in the Polar H10's own memory, so the phone can stay at home: start a
 * recording before the run, then stop and download it afterwards. Downloaded recordings are
 * stored and merged into the matching watch runs (see [RunRepository.addStrapRecording]),
 * then deleted from the strap, which holds only one recording at a time.
 */
class PolarH10(context: Context, private val repository: RunRepository) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = AtomicBoolean(false)
    private val _state = MutableStateFlow(
        PolarH10State(
            deviceId = prefs.getString(KEY_DEVICE_ID, null),
            deviceName = prefs.getString(KEY_DEVICE_NAME, null),
            recordingSinceMs = prefs.getLong(KEY_RECORDING_SINCE, 0L).takeIf { it > 0 },
        ),
    )
    val state: StateFlow<PolarH10State> = _state.asStateFlow()

    /** Strap ids whose internal-recording feature is ready on the current connection. */
    private val readyDevices = MutableStateFlow<Set<String>>(emptySet())

    private val api: PolarBleApi by lazy {
        PolarBleApiDefaultImpl.defaultImplementation(
            appContext,
            setOf(
                PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING,
                PolarBleApi.PolarBleSdkFeature.FEATURE_BATTERY_INFO,
            ),
        ).also { it.setApiCallback(callback) }
    }

    private val callback = object : PolarBleApiCallback() {
        override fun bleSdkFeatureReady(identifier: String, feature: PolarBleApi.PolarBleSdkFeature) {
            if (feature == PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING) {
                readyDevices.update { it + identifier }
            }
        }

        override fun deviceDisconnected(polarDeviceInfo: PolarDeviceInfo) {
            readyDevices.update { it - polarDeviceInfo.deviceId }
        }

        override fun batteryLevelReceived(identifier: String, level: Int) {
            if (identifier == _state.value.deviceId) _state.update { it.copy(batteryPercent = level) }
        }

        // Not used, but abstract in PolarBleApiCallback.
        override fun disInformationReceived(identifier: String, disInfo: DisInfo) = Unit

        override fun htsNotificationReceived(identifier: String, data: PolarHealthThermometerData) = Unit
    }

    /** Looks for a Polar H10 nearby (it wakes when worn) and remembers it. */
    fun findStrap() = operate("Looking for the strap… wear it so it wakes up.") {
        val found = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
            api.searchForDevice().first { it.name.contains("H10", ignoreCase = true) }
        } ?: throw PolarH10Exception("No Polar H10 found. Wear the strap (moist electrodes) and try again.")
        prefs.edit().putString(KEY_DEVICE_ID, found.deviceId).putString(KEY_DEVICE_NAME, found.name).apply()
        _state.update { it.copy(deviceId = found.deviceId, deviceName = found.name) }
        "Found ${found.name}."
    }

    /**
     * Starts a recording on the strap. A recording still on it from before is downloaded first,
     * since the strap holds only one.
     */
    fun startRecording() = operate("Connecting to the strap…") {
        connected { deviceId ->
            val status = api.requestRecordingStatus(deviceId)
            if (!status.supported) throw PolarH10Exception("This strap doesn't support internal recording.")
            if (status.ongoing) {
                val since = startFromId(status.entryId)
                    ?: return@connected "The strap is already recording (started by another app). Tap Import to stop and import it."
                saveRecordingSince(since)
                return@connected "The strap is already recording. Run with your watch, then tap Stop & import."
            }
            // Not recording: anything on the strap was stopped earlier, so only a start this phone saved can date it.
            val leftover = downloadAll(deviceId, knownStartMs = _state.value.recordingSinceMs, stoppedAtMs = null)
            if (leftover.keptOnStrap) return@connected leftover.text
            val startMs = System.currentTimeMillis()
            api.startRecording(
                deviceId,
                "$EXERCISE_PREFIX${startMs / 1000}",
                PolarH10OfflineExerciseApi.RecordingInterval.INTERVAL_1S,
                PolarH10OfflineExerciseApi.SampleType.HR,
            )
            saveRecordingSince(startMs)
            listOfNotNull(
                leftover.text.takeIf { it.isNotEmpty() },
                "Recording started. The phone can stay behind: run with your watch, then tap Stop & import.",
            ).joinToString(" ")
        }
    }

    /** Stops the strap's recording, downloads it, merges it into the runs it covers and deletes it from the strap. */
    fun stopAndImport() = operate("Connecting to the strap…") {
        connected { deviceId ->
            val status = api.requestRecordingStatus(deviceId)
            var stoppedAtMs: Long? = null
            if (status.ongoing) {
                progress("Stopping the recording…")
                api.stopRecording(deviceId)
                stoppedAtMs = System.currentTimeMillis()
            }
            val knownStartMs = startFromId(status.entryId) ?: _state.value.recordingSinceMs
            val outcome = downloadAll(deviceId, knownStartMs, stoppedAtMs)
            if (!outcome.keptOnStrap) saveRecordingSince(null)
            outcome.text.ifEmpty { "No recording on the strap." }
        }
    }

    /** Forgets the strap (another one can then be found). Recordings already imported stay. */
    fun forgetStrap() {
        if (_state.value.busy) return
        prefs.edit().clear().apply()
        _state.update { PolarH10State() }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private class Download(val text: String, val keptOnStrap: Boolean = false)

    /**
     * Downloads, stores and deletes the recording on the strap (it holds one). Its start is
     * [knownStartMs], or, when it was stopped just now at [stoppedAtMs], that time minus its length.
     * The strap keeps no start time of its own (the SDK dates entries when they are listed), so a
     * recording that can be dated neither way stays on the strap rather than being stored at the wrong time.
     */
    private suspend fun downloadAll(deviceId: String, knownStartMs: Long?, stoppedAtMs: Long?): Download {
        val entries = api.listExercises(deviceId).toList()
        if (entries.isEmpty()) return Download("")
        var minutes = 0L
        var runsUpdated = 0
        val skipped = mutableListOf<String>()
        entries.forEachIndexed { i, entry ->
            progress("Downloading the recording…")
            val data = api.fetchExercise(deviceId, entry)
            val samples = data.hrSamples.map { it ?: 0 }
            val interval = data.recordingInterval.coerceAtLeast(1)
            val lengthMs = samples.size * interval * 1000L
            // Only the newest entry can be the one the known start or stop time belongs to.
            val newest = i == entries.lastIndex
            val startMs = if (newest) knownStartMs ?: stoppedAtMs?.minus(lengthMs) else null
            val valid = samples.filter { it in StrapRecordingEntity.MIN_BPM..StrapRecordingEntity.MAX_BPM }
            when {
                valid.isEmpty() && samples.any { it > StrapRecordingEntity.MAX_BPM } -> {
                    skipped += "it holds RR intervals, not heart rate"
                    return@forEachIndexed
                }
                valid.isNotEmpty() && startMs == null -> {
                    skipped += "its start time is unknown (it was started by another app)"
                    return@forEachIndexed
                }
                valid.isNotEmpty() && startMs != null -> {
                    val recording = StrapRecordingEntity.of(
                        deviceId = deviceId,
                        deviceName = DEVICE_LABEL,
                        startEpochMs = startMs,
                        intervalSec = interval,
                        bpm = samples,
                        nowMs = System.currentTimeMillis(),
                    )
                    runsUpdated += repository.addStrapRecording(recording)
                    minutes += lengthMs / 60_000L
                }
                // No valid reading (strap not worn): nothing worth keeping.
            }
            // Only once it is safely stored: the strap holds one recording, and a new one needs the room.
            api.removeExercise(deviceId, entry)
        }
        val imported = when {
            minutes == 0L && runsUpdated == 0 -> ""
            runsUpdated == 0 -> "Imported $minutes min of heart rate. It will be used for the run once your watch's run syncs."
            runsUpdated == 1 -> "Imported $minutes min of heart rate and updated 1 run."
            else -> "Imported $minutes min of heart rate and updated $runsUpdated runs."
        }
        if (skipped.isEmpty()) return Download(imported.ifEmpty { "The recording on the strap had no heart rate (strap not worn?), so it was deleted." })
        val kept = "A recording was left on the strap because ${skipped.joinToString(" and ")}. " +
            "Delete it in Polar's app to free the strap's memory."
        return Download(listOf(imported, kept).filter { it.isNotEmpty() }.joinToString(" "), keptOnStrap = true)
    }

    /** Start time carried by the id this app gives each recording ("RA" + epoch seconds), else null. */
    private fun startFromId(entryId: String?): Long? =
        START_IN_ID.matchEntire(entryId.orEmpty().trim())?.groupValues?.get(1)?.toLongOrNull()?.times(1000)

    /** Connects to the remembered strap, runs [block] once internal recording is ready, then disconnects. */
    private suspend fun connected(block: suspend (String) -> String): String {
        val deviceId = _state.value.deviceId ?: throw PolarH10Exception("Find your strap first.")
        val feature = PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING
        // Still connected from a moment ago: the SDK won't announce the feature again.
        if (!api.isFeatureReady(deviceId, feature)) api.connectToDevice(deviceId)
        try {
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                while (!api.isFeatureReady(deviceId, feature) && deviceId !in readyDevices.value) {
                    withTimeoutOrNull(READY_POLL_MS) { readyDevices.first { deviceId in it } }
                }
            } ?: throw PolarH10Exception("Couldn't reach the strap. Wear it so it wakes up, keep it near the phone and try again.")
            return withTimeout(TRANSFER_TIMEOUT_MS) { block(deviceId) }
        } finally {
            runCatching { api.disconnectFromDevice(deviceId) }
            readyDevices.update { it - deviceId }
        }
    }

    private fun saveRecordingSince(epochMs: Long?) {
        prefs.edit().apply { if (epochMs == null) remove(KEY_RECORDING_SINCE) else putLong(KEY_RECORDING_SINCE, epochMs) }.apply()
        _state.update { it.copy(recordingSinceMs = epochMs) }
    }

    private fun progress(text: String) = _state.update { it.copy(progress = text) }

    /** Runs one strap operation at a time, reporting its outcome as the message. */
    private fun operate(startText: String, block: suspend () -> String) {
        if (!running.compareAndSet(false, true)) return
        _state.update { it.copy(busy = true, progress = startText, message = null) }
        scope.launch {
            var outcome = "Polar H10: stopped."
            try {
                outcome = try {
                    block()
                } catch (e: TimeoutCancellationException) {
                    "Polar H10: the strap stopped responding. Keep it on and near the phone, then try again."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Polar H10: " + (e.message ?: e.javaClass.simpleName)
                }
            } finally {
                running.set(false)
                _state.update { it.copy(busy = false, progress = null, message = outcome) }
            }
        }
    }

    companion object {
        private const val PREFS = "polar_h10"
        private const val KEY_DEVICE_ID = "deviceId"
        private const val KEY_DEVICE_NAME = "deviceName"
        private const val KEY_RECORDING_SINCE = "recordingSince"
        private const val DEVICE_LABEL = "Polar H10"
        private const val EXERCISE_PREFIX = "RA"
        private val START_IN_ID = Regex("""$EXERCISE_PREFIX(\d{9,11})""")
        private const val READY_POLL_MS = 1_000L
        private const val SEARCH_TIMEOUT_MS = 20_000L
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val TRANSFER_TIMEOUT_MS = 180_000L

        /** Runtime permissions Bluetooth needs on this Android version. */
        val permissions: Array<String>
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun formatTime(epochMs: Long): String =
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))
    }
}

class PolarH10Exception(message: String) : Exception(message)
