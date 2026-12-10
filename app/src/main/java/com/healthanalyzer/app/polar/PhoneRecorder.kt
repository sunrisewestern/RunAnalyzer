package com.healthanalyzer.app.polar

import com.healthanalyzer.app.data.StrapRecordingEntity

/**
 * Collects the heart rate streamed live from the strap into a phone copy: one reading per second
 * from [startMs] (0 where none came, e.g. while Bluetooth was down), plus RR intervals. Pure JVM.
 */
class PhoneRecorder(val startMs: Long, bpm: List<Int> = emptyList(), rrMs: List<Int> = emptyList()) {
    private val bpm = bpm.toMutableList()
    private val rrMs = rrMs.toMutableList()

    /** Number of seconds with a reading. */
    var readings: Int = bpm.count(::valid)
        private set

    /**
     * Records [hr] bpm (and its [rr] intervals) received at [atMs], in the nearest whole second, so
     * readings jittering around a second boundary don't leave false gaps. A second already filled
     * keeps its first reading. Ignored before the start or more than [MAX_HOURS] after it.
     */
    fun add(atMs: Long, hr: Int, rr: List<Int> = emptyList()) {
        if (atMs < startMs - 500 || atMs > startMs + MAX_HOURS * 3_600_000L) return
        val second = ((atMs - startMs + 500) / 1000).toInt()
        while (bpm.size <= second) bpm += 0
        if (!valid(hr)) {
            // No contact or no reading: the beats either side aren't one interval.
            markBreak()
            return
        }
        rrMs += rr.filter { it > 0 }
        // Two readings in one second: the first stays, so the grid never shifts.
        if (valid(bpm[second])) return
        readings++
        bpm[second] = hr
    }

    private fun valid(value: Int) = value in StrapRecordingEntity.MIN_BPM..StrapRecordingEntity.MAX_BPM

    /** Marks a break in the connection in the RR intervals, so the gap isn't read as one long beat. */
    fun markBreak() {
        if (rrMs.isNotEmpty() && rrMs.last() != BREAK) rrMs += BREAK
    }

    fun entity(deviceId: String, deviceName: String, nowMs: Long): StrapRecordingEntity =
        StrapRecordingEntity.of(deviceId, deviceName, startMs, 1, bpm, nowMs).copy(
            id = idFor(deviceId, startMs),
            phoneCopy = true,
            rrMsCsv = rrMs.takeIf { it.isNotEmpty() }?.joinToString(","),
        )

    companion object {
        const val BREAK = -1

        /** Longer than any run: guards against a stale copy being carried on days later. */
        const val MAX_HOURS = 12

        /** How long [readings] seconds is, for messages ("12 min", "40 s"). */
        fun describe(readings: Int): String = if (readings < 60) "$readings s" else "${readings / 60} min"

        fun idFor(deviceId: String, startMs: Long) = "$deviceId#$startMs#phone"

        /** Carries on a phone copy saved earlier (after the app was restarted mid-run). */
        fun resume(saved: StrapRecordingEntity): PhoneRecorder = PhoneRecorder(
            saved.startEpochMs,
            saved.bpmCsv.split(',').map { it.trim().toIntOrNull() ?: 0 },
            saved.rrMsCsv?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty(),
        )
    }
}
