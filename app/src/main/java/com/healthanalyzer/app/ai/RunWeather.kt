package com.healthanalyzer.app.ai

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.healthanalyzer.app.data.RoutePoint
import com.healthanalyzer.app.data.RunDetail
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hourly weather at a run's start point for the hours the run lasted, from Open-Meteo. */
data class RunWeather(
    /** Which Open-Meteo data set: [FORECAST] or [ARCHIVE]. */
    val source: String,
    val hours: List<Hour>,
) {
    /** One hour from [epochMs] (UTC, on the hour). °C, %, mm, km/h, WMO weather code. */
    data class Hour(
        val epochMs: Long,
        val temp: Double?,
        val feels: Double?,
        val humidity: Int?,
        val dewPoint: Double?,
        val precipMm: Double?,
        val wind: Double?,
        val gusts: Double?,
        val code: Int?,
    )

    /** Prompt text with one row per hour, times in [zone] (the run's own time zone). */
    fun promptText(zone: ZoneId): String = buildString {
        val model = if (source == ARCHIVE) "Open-Meteo ERA5 reanalysis" else "Open-Meteo weather model"
        appendLine(
            "Weather during the run (looked up by the app for the run's start point and time; $model, hourly; " +
                "model data for the area, not measured on the spot – if the athlete's notes say otherwise, trust the notes):",
        )
        append("local time | °C | feels like °C | humidity % | dew point °C | rain mm | wind km/h (gusts) | sky")
        hours.forEach { hour ->
            append('\n')
            append(
                listOf(
                    Instant.ofEpochMilli(hour.epochMs).atZone(zone).format(HOUR),
                    fmt(hour.temp),
                    fmt(hour.feels),
                    hour.humidity?.toString() ?: "–",
                    fmt(hour.dewPoint),
                    fmt(hour.precipMm),
                    (hour.wind?.roundToInt()?.toString() ?: "–") + (hour.gusts?.let { " (${it.roundToInt()})" } ?: ""),
                    Weather.describe(hour.code),
                ).joinToString(" | "),
            )
        }
    }

    companion object {
        const val FORECAST = "forecast"
        const val ARCHIVE = "archive"
        private val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        private fun fmt(value: Double?) =
            value?.let { String.format(Locale.US, "%.1f", it).removeSuffix(".0") } ?: "–"
    }
}

/**
 * Looks up a run's weather on Open-Meteo (free, no key) for its first GPS point, rounded to about
 * 1 km, and the hours it lasted. A run without GPS (treadmill) gets none. Results are kept per
 * run, so a re-analysis doesn't ask again.
 */
object RunWeatherLookup {
    /** Cache of looked-up weather, by run id. Not backed up: it can be looked up again. */
    private const val CACHE = "run_weather"

    /** The forecast service has past days back to about 92 days; older runs use the archive. */
    private const val FORECAST_DAYS_BACK = 80L

    /** Weather looked up this soon after a run may still change, so it isn't kept. */
    private const val CACHE_AFTER_MS = 3 * 3_600_000L

    private const val HOURLY =
        "temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,precipitation,wind_speed_10m,wind_gusts_10m,weather_code"

    private val gson = Gson()

    /** The run's first plausible GPS point, rounded to 2 decimals (about 1 km). */
    fun startPoint(route: List<RoutePoint>): Pair<Double, Double>? {
        val first = route.sortedBy { it.t }.firstOrNull { point ->
            point.lat.isFinite() && point.lon.isFinite() && abs(point.lat) <= 90 && abs(point.lon) <= 180 &&
                !(abs(point.lat) < 0.001 && abs(point.lon) < 0.001)
        } ?: return null
        fun round(value: Float) = Math.round(value * 100.0) / 100.0
        return round(first.lat) to round(first.lon)
    }

    /** The request for the UTC days the run spans; the forecast service for recent runs, else the archive. */
    fun url(lat: Double, lon: Double, startMs: Long, endMs: Long, nowMs: Long): Pair<String, HttpUrl> {
        val first = Instant.ofEpochMilli(startMs).atZone(ZoneOffset.UTC).toLocalDate()
        val last = Instant.ofEpochMilli(endMs).atZone(ZoneOffset.UTC).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC).toLocalDate()
        val source = if (first.isBefore(today.minusDays(FORECAST_DAYS_BACK))) RunWeather.ARCHIVE else RunWeather.FORECAST
        val base = if (source == RunWeather.ARCHIVE) "https://archive-api.open-meteo.com/v1/archive" else "https://api.open-meteo.com/v1/forecast"
        return source to base.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", lat.toString())
            .addQueryParameter("longitude", lon.toString())
            .addQueryParameter("hourly", HOURLY)
            .addQueryParameter("start_date", first.toString())
            .addQueryParameter("end_date", maxOf(first, last).toString())
            .addQueryParameter("timezone", "GMT")
            .build()
    }

    /**
     * The hours of an Open-Meteo reply (requested with timezone=GMT) that overlap the run, leaving
     * out hours with no values (the archive lags a few days). Null when none are left.
     */
    fun parse(body: String, source: String, startMs: Long, endMs: Long): RunWeather? {
        val root = JsonParser.parseString(body).asJsonObject
        if (root.get("error")?.asBoolean == true) throw IOException(root.get("reason")?.asString ?: "Weather service error")
        val hourly = root.getAsJsonObject("hourly") ?: return null
        val times = hourly.getAsJsonArray("time")?.map { it.asString }.orEmpty()
        fun value(name: String, i: Int): JsonElement? = hourly.getAsJsonArray(name)?.get(i)?.takeUnless { it.isJsonNull }
        val hours = times.indices.mapNotNull { i ->
            val epochMs = LocalDateTime.parse(times[i]).toInstant(ZoneOffset.UTC).toEpochMilli()
            if (epochMs >= endMs || epochMs + 3_600_000L <= startMs) return@mapNotNull null
            RunWeather.Hour(
                epochMs = epochMs,
                temp = value("temperature_2m", i)?.asDouble,
                feels = value("apparent_temperature", i)?.asDouble,
                humidity = value("relative_humidity_2m", i)?.asDouble?.roundToInt(),
                dewPoint = value("dew_point_2m", i)?.asDouble,
                precipMm = value("precipitation", i)?.asDouble,
                wind = value("wind_speed_10m", i)?.asDouble,
                gusts = value("wind_gusts_10m", i)?.asDouble,
                code = value("weather_code", i)?.asDouble?.roundToInt(),
            ).takeIf { it.temp != null || it.code != null }
        }
        return if (hours.isEmpty()) null else RunWeather(source, hours)
    }

    /** The run's weather from the cache, or looked up; null without GPS or when the lookup fails. */
    suspend fun forRun(context: Context, detail: RunDetail, http: OkHttpClient = LlmClients.http): RunWeather? {
        val run = detail.run
        val cache = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        cache.getString(run.id, null)?.let { saved ->
            runCatching { gson.fromJson(saved, RunWeather::class.java) }.getOrNull()?.let { return it }
        }
        val (lat, lon) = startPoint(detail.route) ?: return null
        val nowMs = System.currentTimeMillis()
        val (source, url) = url(lat, lon, run.startEpochMs, run.endEpochMs, nowMs)
        val client = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
        val weather = runCatching {
            parse(Weather.get(client, url.toString()), source, run.startEpochMs, run.endEpochMs)
        }.getOrNull() ?: return null
        if (nowMs - run.endEpochMs > CACHE_AFTER_MS) cache.edit().putString(run.id, gson.toJson(weather)).apply()
        return weather
    }

    /** The weather as prompt text in the run's own time zone, or null. */
    suspend fun promptText(context: Context, detail: RunDetail): String? {
        val zone = detail.run.zoneOffsetSec?.let { ZoneOffset.ofTotalSeconds(it) } ?: ZoneId.systemDefault()
        return forRun(context, detail)?.promptText(zone)
    }
}

/** Which optional parts {{run}} includes; switched on the Analyze tab. Both start on. */
object RunPromptOptions {
    private const val PREFS = "ai_settings"
    private const val WEATHER = "runWeatherInAnalyses"
    private const val HR_TABLE = "hrTableInAnalyses"

    fun weather(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(WEATHER, true)

    fun setWeather(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(WEATHER, on).apply()

    fun hrTable(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HR_TABLE, true)

    fun setHrTable(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HR_TABLE, on).apply()
}
