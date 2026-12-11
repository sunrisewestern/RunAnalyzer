package com.healthanalyzer.app.ai

import com.healthanalyzer.app.data.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset

class RunWeatherTest {

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun point(t: Long, lat: Float, lon: Float) = RoutePoint(t = t, lat = lat, lon = lon, alt = null, acc = null)

    // ---- start point ---- //

    @Test
    fun startPoint_firstPointRoundedToAboutOneKm() {
        val route = listOf(point(2, 43.70001f, -79.41f), point(1, 43.65432f, -79.38765f))
        assertEquals(43.65 to -79.39, RunWeatherLookup.startPoint(route))
    }

    @Test
    fun startPoint_skipsNoFixAndNoGps() {
        assertEquals(43.65 to -79.39, RunWeatherLookup.startPoint(listOf(point(1, 0f, 0f), point(2, 43.65f, -79.39f))))
        assertNull(RunWeatherLookup.startPoint(emptyList()))
    }

    // ---- request ---- //

    @Test
    fun url_recentRunUsesForecastForTheUtcDaysItSpans() {
        // 23:30–00:40 UTC crosses midnight.
        val (source, url) = RunWeatherLookup.url(43.65, -79.39, ms("2026-12-01T23:30:00Z"), ms("2026-12-02T00:40:00Z"), ms("2026-12-10T12:00:00Z"))
        assertEquals(RunWeather.FORECAST, source)
        assertEquals("api.open-meteo.com", url.host)
        assertEquals("2026-12-01", url.queryParameter("start_date"))
        assertEquals("2026-12-02", url.queryParameter("end_date"))
        assertEquals("GMT", url.queryParameter("timezone"))
        assertEquals("43.65", url.queryParameter("latitude"))
        assertTrue(url.queryParameter("hourly")!!.contains("dew_point_2m"))
    }

    @Test
    fun url_oldRunUsesArchive() {
        val (source, url) = RunWeatherLookup.url(43.65, -79.39, ms("2026-06-01T10:00:00Z"), ms("2026-06-01T11:00:00Z"), ms("2026-12-10T12:00:00Z"))
        assertEquals(RunWeather.ARCHIVE, source)
        assertEquals("archive-api.open-meteo.com", url.host)
    }

    // ---- reply ---- //

    private val reply = """
        {"timezone":"GMT","hourly":{
          "time":["2026-12-01T09:00","2026-12-01T10:00","2026-12-01T11:00","2026-12-01T12:00"],
          "temperature_2m":[1.0,2.4,3.0,4.0],
          "apparent_temperature":[-2.0,-1.3,-0.5,0.5],
          "relative_humidity_2m":[90,85,80,75],
          "dew_point_2m":[-0.5,0.1,0.2,0.3],
          "precipitation":[0.0,0.2,0.0,0.0],
          "wind_speed_10m":[10.0,14.4,16.0,12.0],
          "wind_gusts_10m":[20.0,27.7,30.0,25.0],
          "weather_code":[3,61,3,2]}}
    """.trimIndent()

    @Test
    fun parse_keepsTheHoursTheRunOverlaps() {
        // 10:20–11:05 UTC: the 10:00 and 11:00 hours.
        val weather = RunWeatherLookup.parse(reply, RunWeather.FORECAST, ms("2026-12-01T10:20:00Z"), ms("2026-12-01T11:05:00Z"))!!
        assertEquals(listOf(ms("2026-12-01T10:00:00Z"), ms("2026-12-01T11:00:00Z")), weather.hours.map { it.epochMs })
        val first = weather.hours.first()
        assertEquals(2.4, first.temp!!, 0.0)
        assertEquals(85, first.humidity)
        assertEquals(61, first.code)
    }

    @Test
    fun parse_dropsHoursWithoutValues() {
        val lagging = reply.replace("[1.0,2.4,3.0,4.0]", "[1.0,null,null,4.0]").replace("[3,61,3,2]", "[3,null,null,2]")
        assertNull(RunWeatherLookup.parse(lagging, RunWeather.ARCHIVE, ms("2026-12-01T10:20:00Z"), ms("2026-12-01T11:05:00Z")))
    }

    @Test(expected = IOException::class)
    fun parse_errorReplyThrows() {
        RunWeatherLookup.parse("""{"error":true,"reason":"Parameter 'start_date' is out of allowed range"}""", RunWeather.FORECAST, 0, 1)
    }

    // ---- prompt text ---- //

    @Test
    fun promptText_rowsInTheRunsTimeZone() {
        val weather = RunWeatherLookup.parse(reply, RunWeather.FORECAST, ms("2026-12-01T10:20:00Z"), ms("2026-12-01T11:05:00Z"))!!
        val text = weather.promptText(ZoneOffset.ofHours(-5))
        val lines = text.lines()
        assertTrue(lines[0], lines[0].startsWith("Weather during the run (looked up by the app"))
        assertTrue(lines[0], "not measured on the spot" in lines[0] && "trust the notes" in lines[0])
        assertEquals("local time | °C | feels like °C | humidity % | dew point °C | rain mm | wind km/h (gusts) | sky", lines[1])
        assertEquals("05:00 | 2.4 | -1.3 | 85 | 0.1 | 0.2 | 14 (28) | Light rain", lines[2])
        assertEquals("06:00 | 3 | -0.5 | 80 | 0.2 | 0 | 16 (30) | Overcast", lines[3])
        assertEquals(4, lines.size)
    }

    @Test
    fun promptText_namesTheArchive() {
        val weather = RunWeather(RunWeather.ARCHIVE, listOf(RunWeather.Hour(0, 10.0, null, null, null, null, null, null, 0)))
        val text = weather.promptText(ZoneOffset.UTC)
        assertTrue(text, "ERA5 reanalysis" in text)
        assertTrue(text, text.endsWith("00:00 | 10 | – | – | – | – | – | Clear"))
    }
}
