package com.healthanalyzer.app.assistant

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.healthanalyzer.app.BuildConfig
import com.healthanalyzer.app.HealthAnalyzerApp
import com.healthanalyzer.app.ai.KeyCipher
import com.healthanalyzer.app.ai.LlmClients
import com.healthanalyzer.app.ai.PlanWorkoutEntity
import com.healthanalyzer.app.ai.RunNotes
import com.healthanalyzer.app.data.DailyRecoveryEntity
import com.healthanalyzer.app.data.RunEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * The user's own Run Analyzer MCP server (the Cloudflare Worker in mcp-server/), which AI
 * assistants such as Claude and Meta Muse read. [url] is the server's base address, without /mcp.
 * The access token is kept apart, encrypted with the Android Keystore, and never shown again.
 */
data class AssistantServerSettings(val url: String = "", val hasToken: Boolean = false) {
    val configured: Boolean get() = url.isNotBlank() && hasToken

    /** The address to give an AI assistant. */
    val mcpUrl: String get() = if (url.isBlank()) "" else "$url/mcp"

    companion object {
        const val PREFS = "assistant_server"

        /** Hash of each payload the current server already has, keyed "run:<id>" or "day:<date>". */
        const val SENT_PREFS = "assistant_server_sent"

        fun load(context: Context): AssistantServerSettings {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AssistantServerSettings(prefs.getString("url", null).orEmpty(), prefs.contains("token"))
        }

        /** The saved token, or null when there is none or the Keystore can't read it any more. */
        fun token(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", null)
                ?.let { runCatching { KeyCipher.decrypt(it) }.getOrNull() }

        /** What the server accepts: at least 16 visible ASCII characters, no spaces. */
        fun isValidToken(token: String): Boolean = token.trim().let { text -> text.length >= 16 && text.all { it in '!'..'~' } }

        /** Saves [url]; a blank [token] keeps the saved one. A new address or token starts the upload over. */
        fun save(context: Context, url: String, token: String) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val edit = prefs.edit().putString("url", url)
            if (token.isNotBlank()) edit.putString("token", KeyCipher.encrypt(token.trim()))
            if (url != prefs.getString("url", null) || token.isNotBlank()) {
                forgetSent(context)
                // The last upload was to the old server.
                edit.remove("lastUpload").remove("lastOk").remove("lastText")
            }
            edit.apply()
        }

        fun clear(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            forgetSent(context)
        }

        fun forgetSent(context: Context) {
            context.getSharedPreferences(SENT_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }

        /**
         * The base address from what the user typed or pasted (with or without /mcp and a trailing
         * slash), or null when it isn't one. Only https; debug builds also take plain http to the
         * emulator's host or this device, for trying the server locally with `wrangler dev`.
         */
        fun normalizeUrl(input: String, allowLocalHttp: Boolean = BuildConfig.DEBUG): String? {
            val text = input.trim().trimEnd('/').removeSuffix("/mcp").trimEnd('/')
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val local = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            val schemeOk = scheme == "https" || (scheme == "http" && local && allowLocalHttp)
            if (!schemeOk || uri.query != null || uri.fragment != null || uri.userInfo != null) return null
            return scheme + text.substring(scheme.length)
        }
    }
}

/** The last upload to the server, shown in Settings. */
data class AssistantUploadStatus(val finishedEpochMs: Long = 0, val ok: Boolean = true, val text: String = "") {
    companion object {
        fun load(context: Context): AssistantUploadStatus {
            val prefs = context.getSharedPreferences(AssistantServerSettings.PREFS, Context.MODE_PRIVATE)
            return AssistantUploadStatus(prefs.getLong("lastUpload", 0), prefs.getBoolean("lastOk", true), prefs.getString("lastText", null).orEmpty())
        }

        fun save(context: Context, status: AssistantUploadStatus) {
            context.getSharedPreferences(AssistantServerSettings.PREFS, Context.MODE_PRIVATE).edit()
                .putLong("lastUpload", status.finishedEpochMs)
                .putBoolean("lastOk", status.ok)
                .putString("lastText", status.text)
                .apply()
        }
    }
}

/** What the server stores, built from the app's own data. Pure, so it can be unit-tested. */
object AssistantPayload {
    private val LOCAL_START: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    fun run(run: RunEntity, notes: String?, defaultZone: ZoneId = ZoneId.systemDefault()): JsonObject {
        val zone: ZoneId = run.zoneOffsetSec?.let { ZoneOffset.ofTotalSeconds(it) } ?: defaultZone
        val start = Instant.ofEpochMilli(run.startEpochMs).atZone(zone)
        val km = run.distanceM?.takeIf { it.isFinite() && it > 0 }?.div(1000.0)
        // Pace only over a real distance; a few metres give nonsense.
        val paceKm = km?.takeIf { it >= 0.2 && run.durationSec > 0 }
        return JsonObject().apply {
            put("id", run.id)
            put("title", run.title)
            put("type", run.exerciseType)
            put("startEpochMs", run.startEpochMs)
            put("localDate", start.toLocalDate().toString())
            put("localStart", start.format(LOCAL_START))
            put("durationSec", run.durationSec)
            put("distanceKm", km?.let { round(it, 2) })
            put("pacePerKm", paceKm?.let { pace((run.durationSec / it).roundToInt()) })
            put("avgHr", run.meanHeartRate.whole())
            put("maxHr", run.maxHeartRate.whole())
            put("heartRateSource", run.heartRateSource)
            put("avgCadence", run.meanCadence.whole())
            put("elevationGainM", run.altitudeGain.whole())
            put("calories", run.calories.whole()?.takeIf { it > 0 })
            put("avgPowerW", run.meanPower.whole())
            put("vo2Max", run.vo2Max.tenths())
            put("aerobicTrainingEffect", run.aerobicTrainingEffect.tenths())
            put("anaerobicTrainingEffect", run.anaerobicTrainingEffect.tenths())
            put("groundContactMs", run.groundContactMs.whole())
            put("verticalOscillationMm", run.verticalOscillationMm.whole())
            put("verticalRatioPct", run.verticalRatioPct.tenths())
            put("stepLengthMm", run.stepLengthMm.whole())
            put("source", run.sourceOrDefault)
            put("notes", notes?.trim()?.takeIf { it.isNotEmpty() })
        }
    }

    fun recovery(day: DailyRecoveryEntity): JsonObject = JsonObject().apply {
        put("date", day.date)
        put("sleepScore", day.sleepScore)
        put("sleepMinutes", day.sleepMinutes)
        put("deepMinutes", day.deepMinutes)
        put("remMinutes", day.remMinutes)
        put("awakeMinutes", day.awakeMinutes)
        put("energyScore", day.energyScore.whole())
        put("restingHr", day.restingHr)
    }

    fun plan(workout: PlanWorkoutEntity): JsonObject = JsonObject().apply {
        put("date", workout.date)
        put("type", workout.type)
        put("title", workout.title)
        put("distanceKm", workout.distanceKm.tenths())
        put("durationMin", workout.durationMin)
        put("target", workout.target.takeIf { it.isNotBlank() })
        put("notes", workout.notes.takeIf { it.isNotBlank() })
    }

    /** Short hash of a payload, to tell whether the server already has this version. */
    fun fingerprint(json: JsonObject): String =
        MessageDigest.getInstance("SHA-256").digest(json.toString().toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    /** Keys of [payloads] the server doesn't have in this version, in their order. */
    fun changed(payloads: Map<String, JsonObject>, sent: Map<String, String>): List<String> =
        payloads.filter { (key, json) -> sent[key] != fingerprint(json) }.keys.toList()

    fun pace(secPerKm: Int): String = "${secPerKm / 60}'${(secPerKm % 60).toString().padStart(2, '0')}"

    /** Rounded to a whole number; null when unknown, NaN or infinite. */
    private fun Float?.whole(): Int? = this?.takeIf { it.isFinite() }?.roundToInt()

    /** Rounded to one decimal; null when unknown, NaN or infinite. */
    private fun Float?.tenths(): Double? = this?.takeIf { it.isFinite() }?.let { round(it.toDouble(), 1) }

    private fun round(value: Double, places: Int): Double {
        val factor = Math.pow(10.0, places.toDouble())
        return Math.round(value * factor) / factor
    }

    /** Leaves nulls out, so the server stores only what is known. */
    private fun JsonObject.put(name: String, value: Any?) {
        when (value) {
            null -> Unit
            is Number -> addProperty(name, value)
            is Boolean -> addProperty(name, value)
            else -> addProperty(name, value.toString())
        }
    }
}

/**
 * Sends the app's data to the user's server: only runs and recovery days that are new or changed
 * since the last upload, the training plan around today, and the list of run ids still kept (so
 * runs erased here disappear there too).
 */
class AssistantUploader(
    private val app: HealthAnalyzerApp,
    private val http: OkHttpClient = LlmClients.http.newBuilder().readTimeout(60, TimeUnit.SECONDS).pingInterval(0, TimeUnit.SECONDS).build(),
) {
    private companion object {
        /** Runs and days per request; the server takes at most 200 runs and 400 days. */
        const val CHUNK = 200
        const val RECOVERY_DAYS = 365L
        const val MAX_PLAN = 300

        /** Keys in the sent-hashes file besides "run:" and "day:" entries. */
        const val INSTANCE = "instance"
        const val PLAN = "plan"
        val JSON = "application/json".toMediaType()
    }

    /** Uploads and records the outcome; returns the summary or throws. */
    suspend fun upload(): String = withContext(Dispatchers.IO) {
        try {
            val text = send()
            AssistantUploadStatus.save(app, AssistantUploadStatus(System.currentTimeMillis(), true, text))
            text
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) {
                AssistantUploadStatus.save(app, AssistantUploadStatus(System.currentTimeMillis(), false, e.message ?: e.javaClass.simpleName))
            }
            throw e
        }
    }

    private suspend fun send(): String {
        val settings = AssistantServerSettings.load(app)
        val token = AssistantServerSettings.token(app)
        if (!settings.configured || token.isNullOrBlank()) throw IOException("Server address or token missing")
        val sentPrefs = app.getSharedPreferences(AssistantServerSettings.SENT_PREFS, Context.MODE_PRIVATE)

        // Each server database has its own random id: a new or wiped one gets everything again.
        val statusText = call(settings.url, token, "/api/status", null)
        val (instance, serverRuns) = runCatching {
            val status = JsonParser.parseString(statusText).asJsonObject
            status.get("instance").asString to status.get("runs").asInt
        }.getOrElse { throw IOException("No Run Analyzer server at this address") }
        if (instance.isEmpty() || sentPrefs.getString(INSTANCE, null) != instance) {
            sentPrefs.edit().clear().putString(INSTANCE, instance).commit()
        }
        var sent = sentPrefs.all.filterKeys { it != INSTANCE }.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
        // Fewer runs there than were sent (rows deleted on the server): send the runs again.
        if (serverRuns < sent.keys.count { it.startsWith("run:") }) {
            sentPrefs.edit().apply { sent.keys.filter { it.startsWith("run:") }.forEach(::remove) }.commit()
            sent = sent.filterKeys { !it.startsWith("run:") }
        }

        val dao = app.database.runDao()
        val notes = RunNotes.all(app)
        val runs = dao.runsSince(0)
        val today = LocalDate.now()
        val payloads = LinkedHashMap<String, JsonObject>()
        runs.forEach { payloads["run:${it.id}"] = AssistantPayload.run(it, notes[it.id]) }
        dao.recoveryBetween(today.minusDays(RECOVERY_DAYS).toString(), today.toString())
            .forEach { payloads["day:${it.date}"] = AssistantPayload.recovery(it) }
        val changed = AssistantPayload.changed(payloads, sent)

        val planFrom = today.minusDays(28)
        val planTo = today.plusDays(180)
        val plan = app.aiDatabase.aiDao().planBetween(planFrom.toString(), planTo.toString()).take(MAX_PLAN)
        val planJson = JsonObject().apply {
            addProperty("from", planFrom.toString())
            addProperty("to", planTo.toString())
            add("workouts", JsonArray().apply { plan.forEach { add(AssistantPayload.plan(it)) } })
        }
        val planChanged = sent[PLAN] != AssistantPayload.fingerprint(planJson)
        // Prune only when something was erased here, or the server has more runs than this phone.
        val erased = sent.keys.any { it.startsWith("run:") && it !in payloads } || serverRuns > runs.size

        if (changed.isEmpty() && !planChanged && !erased) return "Up to date · ${runs.size} run(s) on the server"
        val chunks = changed.chunked(CHUNK).ifEmpty { listOf(emptyList()) }
        chunks.forEachIndexed { i, keys ->
            val body = JsonObject().apply {
                add("runs", JsonArray().apply { keys.filter { it.startsWith("run:") }.forEach { add(payloads.getValue(it)) } })
                add("recovery", JsonArray().apply { keys.filter { it.startsWith("day:") }.forEach { add(payloads.getValue(it)) } })
                if (i == 0 && planChanged) add("plan", planJson)
                if (i == chunks.lastIndex && erased) add("allRunIds", JsonArray().apply { runs.forEach { add(it.id) } })
            }
            call(settings.url, token, "/api/sync", body)
            sentPrefs.edit().apply {
                keys.forEach { putString(it, AssistantPayload.fingerprint(payloads.getValue(it))) }
                if (i == 0 && planChanged) putString(PLAN, AssistantPayload.fingerprint(planJson))
            }.commit()
        }
        // Runs erased here are gone from the server now; recovery days older than a year just age out.
        sentPrefs.edit().apply { sent.keys.filter { it.contains(':') && it !in payloads }.forEach(::remove) }.commit()
        val newRuns = changed.count { it.startsWith("run:") }
        return "$newRuns run(s) sent · ${runs.size} on the server" + if (planChanged) " · plan ${plan.size} workout(s)" else ""
    }

    /** GET when [body] is null, else POST; returns the response text or throws with the server's reason. */
    private fun call(baseUrl: String, token: String, path: String, body: JsonObject?): String {
        val request = Request.Builder()
            .url(baseUrl + path)
            .header("Authorization", "Bearer $token")
            .apply { if (body != null) post(body.toString().toRequestBody(JSON)) }
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val reason = when (response.code) {
                    401 -> "the token doesn't match the server's ACCESS_TOKEN"
                    404 -> "no Run Analyzer server at this address"
                    else -> text.take(200).ifBlank { response.message }
                }
                throw IOException("Server answered ${response.code}: $reason")
            }
            return text
        }
    }
}
