package com.healthanalyzer.app.polar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.healthanalyzer.app.HealthAnalyzerApp
import com.healthanalyzer.app.MainActivity
import com.healthanalyzer.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the app running while the phone records the chest strap's heart rate during a run (see
 * [PolarH10.startPhoneCopy]), with an ongoing notification showing the live reading. Stops itself
 * when the phone copy ends (Stop & import, or the setting switched off).
 */
class PolarRecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching = false
    private var latestStartId = 0
    private var channelReady = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val strap = (application as HealthAnalyzerApp).polarH10
        val first = notification(statusText(strap.state.value))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, first)
            }
        } catch (e: Exception) {
            // e.g. Bluetooth permission withdrawn, or started from the background.
            Log.w(TAG, "startForeground failed", e)
            if (strap.state.value.phoneStreaming) strap.abandonPhoneCopy("Android didn't allow it to keep running")
            stopSelf()
            return START_NOT_STICKY
        }
        latestStartId = startId
        // A null intent is Android restarting the service: only carry on a copy that was interrupted.
        if (!strap.startPhoneCopy(resumeOnly = intent == null)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Reconnect timers must run with the screen off.
        val lock = wakeLock ?: (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthAnalyzer:strap-recording")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        // Not reference counted: acquiring again restarts the timeout.
        lock.acquire(MAX_HOLD_MS)
        if (!watching) {
            watching = true
            scope.launch {
                strap.state
                    .map { Triple(it.phoneStreaming, it.phoneConnected, it.phoneBpm) }
                    .distinctUntilChanged()
                    .collect { (streaming, connected, bpm) ->
                        if (!streaming) {
                            // Not if a newer start came in meanwhile.
                            if (!strap.state.value.phoneStreaming) stopSelfResult(latestStartId)
                            return@collect
                        }
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIFICATION_ID, notification(statusText(strap.state.value)))
                    }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
    }

    private fun statusText(state: PolarH10State): String = when {
        !state.phoneConnected -> if (state.phoneReadings > 0) "Reconnecting to the strap…" else "Connecting to the strap…"
        state.phoneBpm != null -> "${state.phoneBpm} bpm"
        else -> "Connected, waiting for heart rate…"
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (!channelReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            channelReady = true
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Chest strap recording", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while the phone records your Polar H10's heart rate"
                    setShowBadge(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_stat_heart)
            .setContentTitle("Recording heart rate from Polar H10")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val TAG = "PolarRecording"
        private const val CHANNEL_ID = "strap_recording"
        private const val NOTIFICATION_ID = 4201
        /** As long as a phone copy can last (PhoneRecorder.MAX_HOURS); released when recording stops. */
        private const val MAX_HOLD_MS = PhoneRecorder.MAX_HOURS * 60 * 60 * 1000L
    }
}
