package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Play release hardening (21 Dec 2026): malformed times never crash, and the rain stays in the family. */
class PlaySafetyTest {
    private fun forecast(now: String = "2026-12-21T10:10", rise: String = "2026-12-21T08:19", set: String = "2026-12-21T15:51") = Forecast(
        fetched = 0, nowTime = now, now = 10,
        temp = 6.0, feels = 4.0, humidity = 80, code = 2, isDay = true,
        wind = 10.0, windDir = 200, gusts = null, cloud = 20, visibility = null, uv = 1.0,
        hTime = List(24) { "2026-12-21T%02d:00".format(it) }, hTemp = DoubleArray(24) { 5.0 },
        hCode = IntArray(24) { 2 }, hRain = IntArray(24), hPrecip = DoubleArray(24), hDay = BooleanArray(24) { it in 8..15 },
        dDate = listOf("2026-12-21"), dCode = intArrayOf(2), dMax = doubleArrayOf(7.0), dMin = doubleArrayOf(2.0),
        dRain = intArrayOf(0), dPrecip = doubleArrayOf(0.0), dRise = listOf(rise),
        dSet = listOf(set), dUv = doubleArrayOf(1.0), aqi = null, offset = 0,
    )

    @Test fun wellFormedTimesReadAsBefore() {
        val f = forecast()
        assertEquals(10 * 60 + 10, f.minutes("2026-12-21T10:10"))
        assertEquals(0, f.minutes("2026-12-21T00:00"))
        assertEquals(23 * 60 + 59, f.minutes("2026-12-21T23:59"))
    }

    @Test fun malformedTimesAreMinusOneNotACrash() {
        val f = forecast()
        assertEquals(-1, f.minutes(""))
        assertEquals(-1, f.minutes("2026-12-21"))
        assertEquals(-1, f.minutes("2026-12-21Tab:cd"))
        assertEquals(-1, f.minutes("2026-12-21T1x:30"))
        assertEquals(-1, f.minutes("2026-12-21T25:00"))
        assertEquals(-1, f.minutes("2026-12-21T10:75"))
    }

    @Test fun daylightSurvivesABrokenSunrise() {
        assertEquals(0.5f, forecast(rise = "garbage-in-the-feed").daylight(), 0f)
        assertEquals(0.5f, forecast(rise = "2026-12-21T15:51").daylight(), 0f)   // set not after rise
        assertTrue(forecast().daylight() in 0f..1f)
    }

    @Test fun rainIsSharedOnlyWithCernieraApps() {
        assertTrue(RainProvider.allowed("com.fergusonconsultancy.cielo"))
        assertTrue(RainProvider.allowed("com.fergusonconsultancy.foldwidgets"))
        assertTrue(RainProvider.allowed("com.cerniera.anything"))
        assertFalse(RainProvider.allowed(null))
        assertFalse(RainProvider.allowed("com.example.weatherthief"))
        assertFalse(RainProvider.allowed("com.fergusonconsultancyx.fake"))
    }
}
