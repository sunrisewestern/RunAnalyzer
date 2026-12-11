package com.healthanalyzer.app.assistant

import com.healthanalyzer.app.ai.PlanWorkoutEntity
import com.healthanalyzer.app.data.DailyRecoveryEntity
import com.healthanalyzer.app.data.RunEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class AssistantPayloadTest {

    private fun run(
        id: String = "uid#0",
        start: LocalDateTime = LocalDateTime.of(2026, 12, 10, 23, 30),
        zoneOffsetSec: Int? = 3600,
        distanceM: Float? = 10_000f,
        durationSec: Long = 3_005,
        hr: Float? = 149.6f,
    ) = RunEntity(
        id = id, dataPointUid = "u", exerciseType = "RUNNING",
        startEpochMs = start.toInstant(ZoneOffset.UTC).toEpochMilli(),
        endEpochMs = start.plusSeconds(durationSec).toInstant(ZoneOffset.UTC).toEpochMilli(), zoneOffsetSec = zoneOffsetSec, title = "Evening run",
        durationSec = durationSec, distanceM = distanceM, calories = 0f,
        meanHeartRate = hr, maxHeartRate = hr?.plus(20), minHeartRate = null, meanSpeed = null, maxSpeed = null,
        meanCadence = 171.4f, maxCadence = null, altitudeGain = 42.6f, altitudeLoss = null, maxAltitude = null,
        minAltitude = null, meanPower = null, maxPower = null, vo2Max = 47.26f, stepCount = null,
        sampleCount = 0, routePointCount = 0, sourceAppId = null, sourceDeviceId = null, updatedEpochMs = null,
    )

    @Test fun run_usesTheRunsOwnTimeZoneForTheLocalDate() {
        // 23:30 UTC is already the next day at UTC+1.
        val json = AssistantPayload.run(run(), notes = null, defaultZone = ZoneId.of("UTC"))
        assertEquals("2026-12-11", json["localDate"].asString)
        assertEquals("2026-12-11T00:30", json["localStart"].asString)
    }

    @Test fun run_fallsBackToTheGivenZone() {
        val json = AssistantPayload.run(run(zoneOffsetSec = null), notes = null, defaultZone = ZoneId.of("UTC"))
        assertEquals("2026-12-10", json["localDate"].asString)
    }

    @Test fun run_roundsAndComputesPace() {
        val json = AssistantPayload.run(run(), notes = "  legs heavy \n", defaultZone = ZoneId.of("UTC"))
        assertEquals(10.0, json["distanceKm"].asDouble, 0.0)
        assertEquals("5'01", json["pacePerKm"].asString) // 3005 s / 10 km = 300.5 s, rounds to 301 s
        assertEquals(150, json["avgHr"].asInt)
        assertEquals(171, json["avgCadence"].asInt)
        assertEquals(43, json["elevationGainM"].asInt)
        assertEquals(47.3, json["vo2Max"].asDouble, 0.0)
        assertEquals("legs heavy", json["notes"].asString)
        assertEquals("SAMSUNG", json["source"].asString)
    }

    @Test fun run_leavesUnknownValuesOut() {
        val json = AssistantPayload.run(run(distanceM = null, hr = null), notes = " ", defaultZone = ZoneId.of("UTC"))
        assertFalse(json.has("distanceKm"))
        assertFalse(json.has("pacePerKm"))
        assertFalse(json.has("avgHr"))
        assertFalse(json.has("notes"))
        assertFalse(json.has("calories")) // 0 kcal means not measured
    }

    @Test fun run_survivesBrokenNumbers() {
        val broken = run(hr = Float.NaN, distanceM = Float.POSITIVE_INFINITY)
        val json = AssistantPayload.run(broken, notes = null, defaultZone = ZoneId.of("UTC"))
        assertFalse(json.has("avgHr"))
        assertFalse(json.has("distanceKm"))
        assertFalse(json.has("pacePerKm"))
        // A few metres: distance kept, but no pace.
        val tiny = AssistantPayload.run(run(distanceM = 12f), notes = null, defaultZone = ZoneId.of("UTC"))
        assertEquals(0.01, tiny["distanceKm"].asDouble, 0.0)
        assertFalse(tiny.has("pacePerKm"))
    }

    @Test fun token_mustMatchWhatTheServerAccepts() {
        assertTrue(AssistantServerSettings.isValidToken("0123456789abcdef"))
        assertTrue(AssistantServerSettings.isValidToken("  0123456789abcdef \n"))
        assertFalse(AssistantServerSettings.isValidToken("short"))
        assertFalse(AssistantServerSettings.isValidToken("0123456789 abcdef"))
        assertFalse(AssistantServerSettings.isValidToken("0123456789abcdéf"))
    }

    @Test fun pace_neverShowsSixtySeconds() {
        assertEquals("5'00", AssistantPayload.pace(300))
        assertEquals("4'59", AssistantPayload.pace(299))
        assertEquals("10'05", AssistantPayload.pace(605))
    }

    @Test fun recoveryAndPlan_keepWhatIsKnown() {
        val day = AssistantPayload.recovery(DailyRecoveryEntity(date = "2026-12-10", sleepScore = 81, energyScore = 72.6f))
        assertEquals(81, day["sleepScore"].asInt)
        assertEquals(73, day["energyScore"].asInt)
        assertFalse(day.has("restingHr"))

        val workout = AssistantPayload.plan(PlanWorkoutEntity(date = "2026-12-13", type = "LONG", title = "Long run", distanceKm = 18.04f))
        assertEquals("Long run", workout["title"].asString)
        assertEquals(18.0, workout["distanceKm"].asDouble, 0.0)
        assertFalse(workout.has("target"))
    }

    @Test fun changed_onlyNewOrEditedPayloads() {
        val zone = ZoneId.of("UTC")
        val unchanged = AssistantPayload.run(run(id = "a"), null, zone)
        val edited = AssistantPayload.run(run(id = "b"), "new note", zone)
        val added = AssistantPayload.run(run(id = "c"), null, zone)
        val sent = mapOf(
            "run:a" to AssistantPayload.fingerprint(unchanged),
            "run:b" to AssistantPayload.fingerprint(AssistantPayload.run(run(id = "b"), null, zone)),
        )
        val payloads = linkedMapOf("run:a" to unchanged, "run:b" to edited, "run:c" to added)
        assertEquals(listOf("run:b", "run:c"), AssistantPayload.changed(payloads, sent))
    }

    @Test fun normalizeUrl_acceptsPastedAddresses() {
        val base = "https://run-analyzer-mcp.me.workers.dev"
        assertEquals(base, AssistantServerSettings.normalizeUrl(base))
        assertEquals(base, AssistantServerSettings.normalizeUrl(" $base/mcp/ "))
        assertEquals(base, AssistantServerSettings.normalizeUrl("$base/"))
        assertEquals("http://10.0.2.2:8787", AssistantServerSettings.normalizeUrl("http://10.0.2.2:8787/mcp", allowLocalHttp = true))
        assertEquals(base, AssistantServerSettings.normalizeUrl("HTTPS://run-analyzer-mcp.me.workers.dev"))
    }

    @Test fun normalizeUrl_rejectsUnsafeOrBrokenAddresses() {
        assertNull(AssistantServerSettings.normalizeUrl("http://run-analyzer-mcp.me.workers.dev")) // plain http off this computer
        assertNull(AssistantServerSettings.normalizeUrl("run-analyzer-mcp.me.workers.dev"))
        assertNull(AssistantServerSettings.normalizeUrl("https://x.workers.dev/?token=abc"))
        assertNull(AssistantServerSettings.normalizeUrl("https://user:pw@x.workers.dev"))
        assertNull(AssistantServerSettings.normalizeUrl(""))
        // Release builds never send the token over plain http.
        assertNull(AssistantServerSettings.normalizeUrl("http://10.0.2.2:8787", allowLocalHttp = false))
        assertTrue(AssistantServerSettings(url = "https://x.dev", hasToken = true).configured)
        assertEquals("https://x.dev/mcp", AssistantServerSettings(url = "https://x.dev").mcpUrl)
    }
}
