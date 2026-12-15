package com.healthanalyzer.app.polar

import android.Manifest
import android.content.Context
import android.os.Build
import com.healthanalyzer.app.data.RunRepository
import com.healthanalyzer.app.data.StrapRecordingEntity
import com.polar.androidcommunications.api.ble.model.DisInfo
import com.polar.sdk.api.PolarBleApi
import com.polar.sdk.api.PolarBleApiCallback
import com.polar.sdk.api.PolarBleDisconnectInfo
import com.polar.sdk.api.PolarBleApiDefaultImpl
import com.polar.sdk.api.PolarH10OfflineExerciseApi
import com.polar.sdk.api.model.PolarDeviceInfo
import com.polar.sdk.api.model.PolarHealthThermometerData
import android.content.Intent
import androidx.core.content.ContextCompat
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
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
    /** A live heart-rate check is running (see [PolarH10.checkStrap]). */
    val checking: Boolean = false,
    /** Latest live reading during a check; null before the first one. */
    val liveBpm: Int? = null,
    /** Skin contact during a check; null when the strap doesn't say. */
    val liveContact: Boolean? = null,
    /** Setting: while the strap records, also stream its heart rate to the phone as a backup copy. */
    val recordOnPhone: Boolean = false,
    /** The phone copy is being recorded (the foreground service is running). */
    val phoneStreaming: Boolean = false,
    /** The phone is connected to the strap right now; false while it reconnects. */
    val phoneConnected: Boolean = false,
    val phoneBpm: Int? = null,
    /** Seconds with a reading in the phone copy so far. */
    val phoneReadings: Int = 0,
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
            recordOnPhone = prefs.getBoolean(KEY_RECORD_ON_PHONE, false),
        ),
    )
    val state: StateFlow<PolarH10State> = _state.asStateFlow()

    /** (strap id, feature) pairs ready on the current connection. */
    private val readyFeatures = MutableStateFlow<Set<Pair<String, PolarBleApi.PolarBleSdkFeature>>>(emptySet())

    /** Straps the SDK has a connection to. */
    private val connectedIds = MutableStateFlow<Set<String>>(emptySet())
    private val stopCheck = AtomicBoolean(false)

    /** The phone copy being recorded, if any. */
    @Volatile private var phoneJob: Job? = null

    private val api: PolarBleApi by lazy {
        PolarBleApiDefaultImpl.defaultImplementation(
            appContext,
            setOf(
                PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING,
                PolarBleApi.PolarBleSdkFeature.FEATURE_BATTERY_INFO,
                PolarBleApi.PolarBleSdkFeature.FEATURE_HR,
            ),
        ).also { it.setApiCallback(callback) }
    }

    private val callback = object : PolarBleApiCallback() {
        override fun bleSdkFeatureReady(identifier: String, feature: PolarBleApi.PolarBleSdkFeature) {
            readyFeatures.update { it + (identifier to feature) }
        }

        override fun deviceConnected(polarDeviceInfo: PolarDeviceInfo) {
            connectedIds.update { it + polarDeviceInfo.deviceId }
        }

        override fun deviceDisconnected(polarDeviceInfo: PolarDeviceInfo) {
            readyFeatures.update { ready -> ready.filterNot { it.first == polarDeviceInfo.deviceId }.toSet() }
            connectedIds.update { it - polarDeviceInfo.deviceId }
        }

        // SDK 9 reports a disconnect through this one too, not always through the one above.
        override fun deviceDisconnected(polarDeviceInfo: PolarDeviceInfo, info: PolarBleDisconnectInfo) =
            deviceDisconnected(polarDeviceInfo)

        override fun batteryLevelReceived(identifier: String, level: Int) {
            if (identifier == _state.value.deviceId) _state.update { it.copy(batteryPercent = level) }
        }

        // Not used, but abstract in PolarBleApiCallback.
        override fun disInformationReceived(identifier: String, disInfo: DisInfo) = Unit

        override fun htsNotificationReceived(identifier: String, data: PolarHealthThermometerData) = Unit
    }

    /** Looks for a Polar H10 nearby (it wakes when worn) and remembers it. */
    fun findStrap() = operate("Looking for the strap… wear it so it wakes up.") {
        if (_state.value.phoneStreaming) return@operate "The phone is recording this strap: stop the recording first."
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
        // A copy left from a run the app didn't see end (killed mid-run): store it before a new one starts.
        stopPhoneCopyAndRelease()
        val outcome = connected { deviceId ->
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
            // Whole seconds, like the id the strap keeps, so both ways of dating it agree.
            val startMs = System.currentTimeMillis() / 1000 * 1000
            api.startRecording(
                deviceId,
                "$EXERCISE_PREFIX${startMs / 1000}",
                PolarH10OfflineExerciseApi.RecordingInterval.INTERVAL_1S,
                PolarH10OfflineExerciseApi.SampleType.HR,
            )
            saveRecordingSince(startMs)
            listOfNotNull(
                leftover.text.takeIf { it.isNotEmpty() },
                if (_state.value.recordOnPhone) "Recording started, on the strap and on this phone. Take the phone along, then tap Stop & import."
                else "Recording started. The phone can stay behind: run with your watch, then tap Stop & import.",
            ).joinToString(" ")
        }
        // After connected() has let go of the strap, so its disconnect doesn't cut the stream.
        if (_state.value.recordOnPhone && _state.value.recordingSinceMs != null && !startPhoneService()) {
            return@operate "$outcome But recording on the phone couldn't start: turn \"Also record on this phone\" off and on with the app open."
        }
        outcome
    }

    /** Stops the strap's recording, downloads it, merges it into the runs it covers and deletes it from the strap. */
    fun stopAndImport() = operate("Connecting to the strap…") {
        val phoneCopy = stopPhoneCopyAndRelease()?.let { saved -> "Saved $saved recorded on the phone." }
        // The phone copy is already stored and merged; the strap's own recording can be imported later.
        fun withoutStrap(reason: String) =
            "$phoneCopy The strap's own recording wasn't imported ($reason): tap Stop & import again later."
        val tries = ImportTries()
        val outcome = try {
            // A first connection can fail while the strap is still busy: one tap tries again by itself.
            withRetries(IMPORT_ATTEMPTS, RETRY_DELAY_MS, onRetry = {
                progress("Connecting to the strap again…")
                awaitReleased(settle = true)
            }) {
                strapImport(tries)
            }
        } catch (e: TimeoutCancellationException) {
            // Stored on a try that lost the strap afterwards: imported all the same.
            tries.storedText()?.let { stored -> return@operate listOfNotNull(phoneCopy, stored).joinToString(" ") }
            if (phoneCopy == null) throw e
            return@operate withoutStrap("the strap stopped responding")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tries.storedText()?.let { stored -> return@operate listOfNotNull(phoneCopy, stored).joinToString(" ") }
            if (phoneCopy == null) throw e
            return@operate withoutStrap(e.message ?: e.javaClass.simpleName)
        }
        listOfNotNull(phoneCopy, outcome).joinToString(" ")
    }

    /** What a Stop & import learned on an earlier try, so a retry can still date and report the recording. */
    private class ImportTries {
        /** The recording's start, from the strap's entry id (gone once it is stopped). */
        var startMs: Long? = null

        /** When the recording was stopped; noted before asking, in case the strap's answer is lost. */
        var stoppedAtMs: Long? = null

        /** Minutes stored per recording id, for when it was deleted from the strap but the answer was lost. */
        val storedMinutes = mutableMapOf<String, Long>()

        /** What an earlier try stored, or null when it stored nothing. */
        fun storedText(): String? {
            if (storedMinutes.isEmpty()) return null
            val minutes = storedMinutes.values.sum()
            return if (minutes > 0) "Imported $minutes min of heart rate." else "Imported the strap's recording."
        }
    }

    /** Stops, downloads and stores the strap's recording; [tries] carries what an earlier try learned. */
    private suspend fun strapImport(tries: ImportTries): String {
        return connected { deviceId ->
            val status = api.requestRecordingStatus(deviceId)
            // Before stopping: the entry id (which dates the recording) is gone once it is stopped.
            startFromId(status.entryId)?.let { tries.startMs = it }
            if (status.ongoing) {
                progress("Stopping the recording…")
                tries.stoppedAtMs = System.currentTimeMillis()
                api.stopRecording(deviceId)
                tries.stoppedAtMs = System.currentTimeMillis()
            }
            val knownStartMs = tries.startMs ?: _state.value.recordingSinceMs
            val outcome = downloadAll(deviceId, knownStartMs, tries.stoppedAtMs) { id, minutes -> tries.storedMinutes[id] = minutes }
            if (!outcome.keptOnStrap) saveRecordingSince(null)
            outcome.text.ifEmpty { tries.storedText() ?: "No recording on the strap." }
        }
    }

    /** Turns the phone copy on or off; while the strap is recording this starts or stops it now. */
    fun setRecordOnPhone(on: Boolean) {
        prefs.edit().putBoolean(KEY_RECORD_ON_PHONE, on).apply()
        _state.update { it.copy(recordOnPhone = on) }
        when {
            on && _state.value.recordingSinceMs != null -> if (!startPhoneService()) {
                _state.update { it.copy(message = "Polar H10: couldn't start recording on the phone. Try the switch again with the app open.") }
            }
            !on -> scope.launch {
                val saved = stopPhoneCopy()
                if (saved != null) _state.update { it.copy(message = "Stopped recording on the phone and saved $saved.") }
            }
        }
    }

    /** Starts [PolarRecordingService]; false when Android refuses (e.g. the app is in the background). */
    private fun startPhoneService(): Boolean = try {
        ContextCompat.startForegroundService(appContext, Intent(appContext, PolarRecordingService::class.java))
        true
    } catch (e: Exception) {
        false
    }

    /** Bumped by every start and stop, so an older start or stop can tell it was overtaken. */
    private val phoneGeneration = AtomicInteger(0)

    /** One start or stop of the phone copy at a time. */
    private val phoneLock = Mutex()

    /**
     * Starts streaming the strap's heart rate into the phone copy. Called by [PolarRecordingService];
     * does nothing when already running. With [resumeOnly] (Android restarted the service) it only
     * carries on a copy that was interrupted, never starts a new one. Returns false when there is
     * nothing to record.
     */
    fun startPhoneCopy(resumeOnly: Boolean): Boolean {
        val deviceId = _state.value.deviceId ?: return false
        if (_state.value.recordingSinceMs == null || !_state.value.recordOnPhone) return false
        val savedSince = prefs.getLong(KEY_PHONE_SINCE, 0L).takeIf { it > 0 }
        if (resumeOnly && savedSince == null) return false
        if (_state.value.phoneStreaming && phoneJob?.isActive == true) return true
        val generation = phoneGeneration.incrementAndGet()
        updateIfLatest(generation) { it.copy(phoneStreaming = true, phoneConnected = false, phoneBpm = null) }
        scope.launch {
            phoneLock.withLock {
                // A stop or a newer start came in since: leave it to that one.
                if (phoneGeneration.get() != generation) return@withLock
                // A stream still winding down (it ended by itself): let it store its copy, then carry that on.
                phoneJob?.cancelAndJoin()
                val sinceMs = prefs.getLong(KEY_PHONE_SINCE, 0L).takeIf { it > 0 }
                    ?: (System.currentTimeMillis() / 1000 * 1000).also { prefs.edit().putLong(KEY_PHONE_SINCE, it).apply() }
                phoneJob = scope.launch { streamToPhone(deviceId, sinceMs, generation) }
            }
        }
        return true
    }

    /**
     * Stops the phone copy (see [stopPhoneCopy]) and waits until its connection to the strap has
     * closed: connecting again while it closes fails, which made Stop & import need a second tap.
     */
    private suspend fun stopPhoneCopyAndRelease(): String? {
        val wasStreaming = _state.value.phoneStreaming
        val saved = stopPhoneCopy()
        awaitReleased(settle = wasStreaming)
        return saved
    }

    /**
     * Waits until the SDK's connection to the strap has closed (at most [RELEASE_TIMEOUT_MS]), then
     * [RELEASE_SETTLE_MS] more when it was open or [settle] asks for it.
     */
    private suspend fun awaitReleased(settle: Boolean) {
        val deviceId = _state.value.deviceId ?: return
        val wasConnected = deviceId in connectedIds.value
        if (wasConnected) withTimeoutOrNull(RELEASE_TIMEOUT_MS) { connectedIds.first { deviceId !in it } }
        if (wasConnected || settle) delay(RELEASE_SETTLE_MS)
    }

    /**
     * Stops the phone copy and stores it, merged into the runs it covers. Also finishes a copy
     * left behind when the app was killed mid-run. Returns how much was saved ("12 min"), or null.
     */
    suspend fun stopPhoneCopy(): String? {
        val generation = phoneGeneration.incrementAndGet()
        val saved = phoneLock.withLock {
            val job = phoneJob
            phoneJob = null
            lastPhoneCopy = null
            if (job != null) {
                job.cancelAndJoin()
            } else {
                finishOrphanedPhoneCopy()
            }
            prefs.edit().remove(KEY_PHONE_SINCE).apply()
            lastPhoneCopy
        }
        updateIfLatest(generation) { it.copy(phoneStreaming = false, phoneConnected = false, phoneBpm = null, phoneReadings = 0) }
        return saved
    }

    /** Changes the state only while [generation] is the latest start or stop, atomically with that check. */
    private fun updateIfLatest(generation: Int, change: (PolarH10State) -> PolarH10State) {
        _state.update { if (phoneGeneration.get() == generation) change(it) else it }
    }

    /** The phone copy lost its foreground service (Android refused it): stop it rather than run unprotected. */
    fun abandonPhoneCopy(reason: String) {
        scope.launch {
            val saved = stopPhoneCopy()
            val kept = saved?.let { " Saved $it recorded so far." }.orEmpty()
            _state.update { it.copy(message = "Polar H10: recording on the phone stopped ($reason).$kept") }
        }
    }

    /** A copy saved mid-run whose stream died with the app: store it as it is. */
    private suspend fun finishOrphanedPhoneCopy() {
        val sinceMs = prefs.getLong(KEY_PHONE_SINCE, 0L).takeIf { it > 0 } ?: return
        val deviceId = _state.value.deviceId ?: return
        val saved = repository.strapRecording(PhoneRecorder.idFor(deviceId, sinceMs)) ?: return
        val recorder = PhoneRecorder.resume(saved)
        if (recorder.readings > 0) {
            // If this fails the copy is still stored, from the saves during the run, and merged at the next sync.
            try {
                repository.addStrapRecording(recorder.entity(deviceId, DEVICE_LABEL, System.currentTimeMillis()))
                lastPhoneCopy = PhoneRecorder.describe(recorder.readings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Storing the phone copy failed", e)
            }
        }
    }

    @Volatile private var lastPhoneCopy: String? = null

    /** Streams until cancelled, reconnecting whenever the link drops, and saves the copy as it goes. */
    private suspend fun streamToPhone(deviceId: String, sinceMs: Long, generation: Int) {
        val recorder = repository.strapRecording(PhoneRecorder.idFor(deviceId, sinceMs))
            ?.let { PhoneRecorder.resume(it).apply { markBreak() } } ?: PhoneRecorder(sinceMs)
        // Reading times follow the monotonic clock from here, so a wall-clock change mid-run can't shift them.
        val wallBase = System.currentTimeMillis()
        val elapsedBase = SystemClock.elapsedRealtime()
        fun now() = wallBase + (SystemClock.elapsedRealtime() - elapsedBase)
        var savedAt = SystemClock.elapsedRealtime()
        suspend fun save() {
            try {
                repository.saveStrapRecording(recorder.entity(deviceId, DEVICE_LABEL, now()))
                savedAt = SystemClock.elapsedRealtime()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Saving the phone copy failed", e)
            }
        }
        try {
            while (true) {
                try {
                    awaitReady(deviceId, PolarBleApi.PolarBleSdkFeature.FEATURE_HR)
                    _state.update { it.copy(phoneConnected = true) }
                    coroutineScope {
                        var lastData = SystemClock.elapsedRealtime()
                        // A link that goes quiet without an error is treated as dropped.
                        val watchdog = launch {
                            while (true) {
                                delay(STREAM_WATCHDOG_MS / 4)
                                if (SystemClock.elapsedRealtime() - lastData > STREAM_WATCHDOG_MS) throw PolarH10Exception("The strap went quiet.")
                            }
                        }
                        api.startHrStreaming(deviceId).collect { data ->
                            val at = now()
                            lastData = SystemClock.elapsedRealtime()
                            val samples = data.samples
                            samples.forEachIndexed { i, sample ->
                                // No skin contact: the reading is noise.
                                val hr = if (sample.contactStatusSupported && !sample.contactStatus) 0 else sample.hr
                                // Several readings in one packet were a second apart, the last one now.
                                val atMs = at - (samples.lastIndex - i) * 1000L
                                recorder.add(atMs, hr, if (sample.rrAvailable) sample.rrsMs else emptyList())
                            }
                            val bpm = samples.lastOrNull()
                                ?.takeIf { !it.contactStatusSupported || it.contactStatus }
                                ?.hr?.takeIf { it > 0 }
                            _state.update { it.copy(phoneConnected = true, phoneBpm = bpm, phoneReadings = recorder.readings) }
                            if (SystemClock.elapsedRealtime() - savedAt >= PHONE_SAVE_EVERY_MS) save()
                        }
                        watchdog.cancel()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Out of range, Bluetooth off, another app's hold: wait and try again.
                }
                recorder.markBreak()
                save()
                _state.update { it.copy(phoneConnected = false, phoneBpm = null) }
                runCatching { api.disconnectFromDevice(deviceId) }
                readyFeatures.update { features -> features.filterNot { it.first == deviceId }.toSet() }
                delay(RECONNECT_DELAY_MS)
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { api.disconnectFromDevice(deviceId) }
                readyFeatures.update { features -> features.filterNot { it.first == deviceId }.toSet() }
                if (recorder.readings > 0) {
                    runCatching { repository.addStrapRecording(recorder.entity(deviceId, DEVICE_LABEL, now())) }
                        .onSuccess { lastPhoneCopy = PhoneRecorder.describe(recorder.readings) }
                }
                // Ended by itself (not by a stop or a newer start): say so.
                updateIfLatest(generation) { it.copy(phoneStreaming = false, phoneConnected = false, phoneBpm = null, phoneReadings = 0) }
            }
        }
    }

    /**
     * Shows the strap's live heart rate for up to [CHECK_MS], to confirm skin contact before a
     * run. Nothing is stored, and a recording on the strap carries on.
     */
    fun checkStrap() {
        if (_state.value.phoneStreaming) {
            val bpm = _state.value.phoneBpm
            _state.update {
                it.copy(message = if (bpm != null) "Strap OK: $bpm bpm, as the phone is recording it." else "The phone is reconnecting to the strap…")
            }
            return
        }
        stopCheck.set(false)
        operate("Connecting to the strap…", checking = true) {
            connected(PolarBleApi.PolarBleSdkFeature.FEATURE_HR) { deviceId ->
                progress("Reading heart rate…")
                var lastBpm: Int? = null
                var contact: Boolean? = null
                withTimeoutOrNull(CHECK_MS) {
                    api.startHrStreaming(deviceId)
                        .takeWhile { !stopCheck.get() }
                        .collect { data ->
                            val sample = data.samples.lastOrNull() ?: return@collect
                            contact = sample.contactStatus.takeIf { sample.contactStatusSupported }
                            lastBpm = sample.hr.takeIf { it > 0 && contact != false }
                            _state.update { it.copy(liveBpm = lastBpm, liveContact = contact) }
                        }
                }
                val bpm = lastBpm
                when {
                    bpm != null -> "Strap OK: $bpm bpm" + if (contact == true) " with good skin contact." else "."
                    contact == false -> "The strap is connected but has no skin contact. Moisten the electrodes and tighten the strap."
                    else -> "No heart rate came from the strap. Moisten the electrodes and try again."
                }
            }
        }
    }

    /** Ends a running [checkStrap] early. */
    fun stopChecking() = stopCheck.set(true)

    /** Forgets the strap (another one can then be found). Recordings already imported stay. */
    fun forgetStrap() {
        if (_state.value.busy || _state.value.phoneStreaming || _state.value.recordingSinceMs != null) return
        val recordOnPhone = _state.value.recordOnPhone
        prefs.edit().clear().putBoolean(KEY_RECORD_ON_PHONE, recordOnPhone).apply()
        _state.update { PolarH10State(recordOnPhone = recordOnPhone) }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private class Download(val text: String, val keptOnStrap: Boolean = false)

    /**
     * Downloads, stores and deletes the recording on the strap (it holds one). Its start is
     * [knownStartMs], or, when it was stopped just now at [stoppedAtMs], that time minus its length.
     * The strap keeps no start time of its own (the SDK dates entries when they are listed), so a
     * recording that can be dated neither way stays on the strap rather than being stored at the wrong time.
     */
    private suspend fun downloadAll(
        deviceId: String,
        knownStartMs: Long?,
        stoppedAtMs: Long?,
        onStored: (id: String, minutes: Long) -> Unit = { _, _ -> },
    ): Download {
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
                    onStored(recording.id, lengthMs / 60_000L)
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

    /** Connects to the remembered strap, runs [block] once [feature] is ready, then disconnects. */
    private suspend fun connected(
        feature: PolarBleApi.PolarBleSdkFeature = PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING,
        block: suspend (String) -> String,
    ): String {
        val deviceId = _state.value.deviceId ?: throw PolarH10Exception("Find your strap first.")
        try {
            awaitReady(deviceId, feature)
            return withTimeout(TRANSFER_TIMEOUT_MS) { block(deviceId) }
        } finally {
            runCatching { api.disconnectFromDevice(deviceId) }
            readyFeatures.update { features -> features.filterNot { it.first == deviceId }.toSet() }
        }
    }

    /** Connects to [deviceId] if needed and waits until [feature] is ready. */
    private suspend fun awaitReady(deviceId: String, feature: PolarBleApi.PolarBleSdkFeature) {
        val ready = deviceId to feature
        // Still connected from a moment ago: the SDK won't announce the feature again.
        if (!api.isFeatureReady(deviceId, feature)) api.connectToDevice(deviceId)
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            while (!api.isFeatureReady(deviceId, feature) && ready !in readyFeatures.value) {
                withTimeoutOrNull(READY_POLL_MS) { readyFeatures.first { ready in it } }
            }
        } ?: throw PolarH10Exception("Couldn't reach the strap. Wear it so it wakes up, keep it near the phone and try again.")
    }

    private fun saveRecordingSince(epochMs: Long?) {
        prefs.edit().apply { if (epochMs == null) remove(KEY_RECORDING_SINCE) else putLong(KEY_RECORDING_SINCE, epochMs) }.apply()
        _state.update { it.copy(recordingSinceMs = epochMs) }
    }

    private fun progress(text: String) = _state.update { it.copy(progress = text) }

    /** Runs one strap operation at a time, reporting its outcome as the message. */
    private fun operate(startText: String, checking: Boolean = false, block: suspend () -> String) {
        if (!running.compareAndSet(false, true)) return
        _state.update {
            it.copy(busy = true, checking = checking, liveBpm = null, liveContact = null, progress = startText, message = null)
        }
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
                _state.update {
                    it.copy(busy = false, checking = false, liveBpm = null, liveContact = null, progress = null, message = outcome)
                }
            }
        }
    }

    companion object {
        private const val PREFS = "polar_h10"
        private const val KEY_DEVICE_ID = "deviceId"
        private const val KEY_DEVICE_NAME = "deviceName"
        private const val KEY_RECORDING_SINCE = "recordingSince"
        private const val KEY_RECORD_ON_PHONE = "recordOnPhone"
        private const val TAG = "PolarH10"
        private const val KEY_PHONE_SINCE = "phoneSince"
        private const val PHONE_SAVE_EVERY_MS = 30_000L
        private const val RECONNECT_DELAY_MS = 5_000L
        private const val STREAM_WATCHDOG_MS = 20_000L
        private const val DEVICE_LABEL = "Polar H10"
        private const val EXERCISE_PREFIX = "RA"
        private val START_IN_ID = Regex("""$EXERCISE_PREFIX(\d{9,11})""")
        private const val READY_POLL_MS = 1_000L
        private const val SEARCH_TIMEOUT_MS = 20_000L
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val TRANSFER_TIMEOUT_MS = 180_000L

        /** Longest wait for the phone copy's connection to close before connecting again. */
        private const val RELEASE_TIMEOUT_MS = 8_000L

        /** A pause after it closed, before the strap takes a new connection. */
        private const val RELEASE_SETTLE_MS = 1_500L

        /** Tries of the strap's part of Stop & import, and the wait between them. */
        private const val IMPORT_ATTEMPTS = 2
        private const val RETRY_DELAY_MS = 3_000L
        private const val CHECK_MS = 30_000L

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
