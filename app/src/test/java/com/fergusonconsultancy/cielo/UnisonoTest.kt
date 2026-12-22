package com.fergusonconsultancy.cielo

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unisono: Cielo shares its home forecast with Fold Widgets. */
class UnisonoTest {
    private val half = 30 * 60_000L

    @Test fun freshCopyIsKept() = assertFalse(Unisono.stale(1_000_000L, 1_000_000L + half - 1, half))
    @Test fun oldCopyIsFetchedAgain() = assertTrue(Unisono.stale(1_000_000L, 1_000_000L + half + 1, half))
    @Test fun copyWithNoTimeIsFetchedAgain() = assertTrue(Unisono.stale(0L, 5L, half))

    /** The place leaves Cielo only for Fold Widgets and Sveglia (Accordo), by exact name. */
    @Test fun onlyTheTwoReadersSeeThePlace() {
        assertTrue(Unisono.reads("com.fergusonconsultancy.foldwidgets"))
        assertTrue(Unisono.reads("com.cerniera.sveglia"))
        assertFalse(Unisono.reads("com.cerniera.sveglia.fake"))
        assertFalse(Unisono.reads("com.cerniera.nodo"))
        assertFalse(Unisono.reads("com.example.app"))
        assertFalse(Unisono.reads(null))
    }

    /** The fields added for the widget's tiles must not disturb Cielo's own reading. */
    @Test fun extraFieldsLeaveCielosForecastAlone() {
        val days = listOf("2026-12-13", "2026-12-14")
        val hours = days.flatMap { d -> (0 until 24).map { "%sT%02d:00".format(d, it) } }
        val j = JSONObject()
            .put("current", JSONObject().put("time", "2026-12-14T13:00").put("temperature_2m", 7.0).put("weather_code", 3)
                .put("is_day", 1).put("pressure_msl", 1004.2).put("dew_point_2m", 4.1))
            .put("hourly", JSONObject().put("time", JSONArray(hours)).put("temperature_2m", JSONArray(hours.map { 5.0 })))
            .put("daily", JSONObject().put("time", JSONArray(days))
                .put("temperature_2m_max", JSONArray(listOf(6.0, 8.0))).put("temperature_2m_min", JSONArray(listOf(1.0, 3.0))))
            .put("aq", JSONObject().put("european_aqi", 18).put("grass_pollen", 0.0).put("birch_pollen", 0.4).put("alder_pollen", 2.5))
        val f = Weather.parse(j)
        assertEquals(7.0, f.temp, 0.0)
        assertEquals(18, f.aqi)
        assertEquals(listOf("2026-12-14"), f.dDate)
    }
}
