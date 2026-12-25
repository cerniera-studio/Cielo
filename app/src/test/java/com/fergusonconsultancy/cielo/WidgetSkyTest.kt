package com.fergusonconsultancy.cielo

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Cielo's widget: the forecast Cielo keeps, brought to the present and into the chosen units. */
class WidgetSkyTest {
    private val day = LocalDate.of(2026, 12, 25)
    private fun at(h: Int, m: Int = 0, d: Long = 0) = day.plusDays(d).atTime(h, m).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** Fetched at 09:05 in a place [offset] hours ahead; each hour's temperature is its hour of day, tomorrow's 100 more. */
    private fun kept(offset: Int = 0): String {
        val days = (-1L..2L).map { day.plusDays(it).toString() }
        val hours = days.flatMap { d -> (0 until 24).map { "%sT%02d:00".format(d, it) } }
        return JSONObject().put("fetched", at(9, 5) - offset * 3_600_000L).put("utc_offset_seconds", offset * 3600)
            .put("current", JSONObject().put("time", "${day}T09:00").put("temperature_2m", 9.4).put("apparent_temperature", 5.0).put("weather_code", 3)
                .put("is_day", 1).put("wind_speed_10m", 20.0).put("visibility", 9000.0).put("dew_point_2m", 0.0))
            .put("hourly", JSONObject().put("time", JSONArray(hours)).put("temperature_2m", JSONArray(hours.indices.map { (it % 24) + if (it >= 48) 100.0 else 0.0 }))
                .put("weather_code", JSONArray(hours.map { 2 })).put("is_day", JSONArray(hours.map { 1 })).put("precipitation_probability", JSONArray(hours.map { 5 })))
            .put("daily", JSONObject().put("time", JSONArray(days)).put("weather_code", JSONArray(days.map { 3 }))
                .put("temperature_2m_max", JSONArray(listOf(1.0, 10.0, 20.0, 30.0))).put("temperature_2m_min", JSONArray(listOf(0.0, 1.0, 2.0, 3.0)))
                .put("sunrise", JSONArray(days.map { "${it}T08:20" })).put("sunset", JSONArray(days.map { "${it}T15:50" })))
            .toString()
    }

    @Test fun freshIsShownAsFetched() {
        val f = WidgetSky.card(kept(), false, at(9, 40))!!
        assertEquals(9.4, f.temp, 0.0); assertEquals(20.0, f.wind!!, 0.0); assertEquals(10, f.hours.first().hour); assertEquals(10.0, f.high, 0.0)
    }

    @Test fun theNextHourIsTakenFromTheForecast() {
        val f = WidgetSky.card(kept(), false, at(10, 10))!!
        assertEquals(10.0, f.temp, 0.0); assertEquals(11, f.hours.first().hour)
        assertNotNull(f.wind)   // an hour old: the wind still stands
    }

    @Test fun overnightWithNoSignalItMovesToTheNewDay() {
        val f = WidgetSky.card(kept(), false, at(7, 30, 1))!!
        assertEquals(107.0, f.temp, 0.0); assertEquals(20.0, f.high, 0.0); assertEquals("2026-12-26", f.days.first().date)
        assertNull(f.wind); assertNull(f.feels); assertNull(f.visibility)
    }

    @Test fun pastTheForecastItSaysNothing() = assertNull(WidgetSky.card(kept(), false, at(9, 0, 5)))
    @Test fun brokenSaysNothing() = assertNull(WidgetSky.card("{", false, at(9)))

    @Test fun thePlacesOwnClockDecidesTheHour() {
        // 01:30 UTC is 10:30 in Tokyo
        val f = WidgetSky.card(kept(9), false, at(1, 30))!!
        assertEquals(10.0, f.temp, 0.0); assertEquals(11, f.hours.first().hour)
        assertEquals("10:30", WidgetSky.words(Units(false, "mph"), f, at(1, 30)).clock())
    }

    @Test fun fahrenheitEverywhere() {
        val f = WidgetSky.card(kept(), true, at(9, 10))!!
        assertEquals(48.92, f.temp, 0.01); assertEquals(41.0, f.feels!!, 0.0); assertEquals(50.0, f.high, 0.0); assertEquals(50.0, f.hours.first().temp, 0.0); assertEquals(32.0, f.dew!!, 0.0)
    }

    @Test fun cielosUnitsAndWords() {
        val f = WidgetSky.card(kept(), false, at(9, 10))!!
        assertEquals("12 mph", WidgetSky.words(Units(false, "mph"), f, 0).wind(20.0))
        assertEquals("20 km/h", WidgetSky.words(Units(false, "kmh"), f, 0).wind(20.0))
        assertEquals("6 m/s", WidgetSky.words(Units(false, "ms"), f, 0).wind(20.0))
        val w = WidgetSky.words(Units(false, "mph"), f, 0)
        assertEquals("Clear night", w.sky(0, false)); assertEquals("Clear", w.sky(0, true))
        assertEquals("9 km", w.sight(9000.0)); assertEquals("800 m", w.sight(800.0))
        val m = WidgetSky.words(Units(false, "mph", "m"), f, 0)
        assertEquals("9,000 m", m.sight(9000.0)); assertEquals("24,100 m", m.sight(24_140.0)); assertEquals("800 m", m.sight(800.0))
        assertEquals("4.3 km", Units(false, "mph").s(4_300.0)); assertEquals("1 km", Units(false, "mph").s(1000.0)); assertEquals("1,000 m", Units(false, "mph", "m").s(1000.0))
    }
}
