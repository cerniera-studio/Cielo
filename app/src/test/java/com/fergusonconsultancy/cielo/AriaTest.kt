package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AriaTest {
    private val leeds = Place(Place.id(53.7997, -1.5492), "Leeds", "England, United Kingdom", 53.7997, -1.5492)
    private val noon = Instant.parse("2026-12-17T12:00:00Z").toEpochMilli()
    private val midnight = Instant.parse("2026-12-17T00:30:00Z").toEpochMilli()

    private fun f(
        fetched: Long = noon, code: Int = 0, wind: Double? = 3.0, dir: Int? = 270, gusts: Double? = null,
        cloud: Int? = 5, vis: Double? = 30_000.0, mm: Double = 0.0, chance: Int = 0, codes: IntArray? = null,
    ) = Forecast(
        fetched = fetched, nowTime = "2026-12-17T12:00", now = 12,
        temp = 6.0, feels = 4.0, humidity = 80, code = code, isDay = true,
        wind = wind, windDir = dir, gusts = gusts, cloud = cloud, visibility = vis, uv = 1.0,
        hTime = List(24) { "2026-12-17T%02d:00".format(it) }, hTemp = DoubleArray(24) { 5.0 },
        hCode = codes ?: IntArray(24) { code }, hRain = IntArray(24) { chance }, hPrecip = DoubleArray(24) { mm },
        hDay = BooleanArray(24) { it in 8..15 },
        dDate = listOf("2026-12-17"), dCode = intArrayOf(code), dMax = doubleArrayOf(7.0), dMin = doubleArrayOf(3.0),
        dRain = intArrayOf(chance), dPrecip = doubleArrayOf(mm * 24), dRise = listOf("2026-12-17T08:20"),
        dSet = listOf("2026-12-17T15:35"), dUv = doubleArrayOf(0.5), aqi = null, offset = 0,
    )

    @Test fun clearStillDayPlaysTheEntranceAsItWas() {
        val a = Aria.of(leeds, f(), noon)
        assertTrue(a.still)
        assertFalse(a.night)
        assertEquals(0f, a.rain, 0f)
    }

    @Test fun westerlyDriftsRightAndGustsCarryPast() {
        // A wind from the west (270°) blows toward the east: pieces travel left to right
        val a = Aria.of(leeds, f(wind = 50.0, dir = 270, gusts = 80.0), noon)
        assertEquals(1f, a.dx, 0.01f)
        assertEquals(0f, a.dy, 0.01f)
        assertTrue(a.gust > 0.5f)
        assertFalse(a.still)
    }

    @Test fun northerlyDriftsDownTheScreen() {
        val a = Aria.of(leeds, f(wind = 50.0, dir = 0), noon)
        assertEquals(0f, a.dx, 0.01f)
        assertEquals(1f, a.dy, 0.01f)
    }

    @Test fun calmBelowSixKmhDoesNotMove() {
        val a = Aria.of(leeds, f(wind = 5.0, dir = 90), noon)
        assertEquals(0f, a.wind, 0f)
    }

    @Test fun drizzleBarelyMovesDownpourLands() {
        val drizzle = Aria.of(leeds, f(code = 51, mm = 0.1, chance = 60, cloud = 100), noon)
        val downpour = Aria.of(leeds, f(code = 65, mm = 6.0, chance = 95, cloud = 100), noon)
        assertEquals(0.25f, drizzle.rain, 0.01f)
        assertEquals(1f, downpour.rain, 0.01f)
        assertFalse(downpour.snow)
    }

    @Test fun snowIsSnow() {
        val a = Aria.of(leeds, f(code = 73, mm = 1.0, chance = 80), noon)
        assertTrue(a.snow)
        assertTrue(a.rain > 0.25f)
    }

    @Test fun cloudVeilsAndFogHazes() {
        assertEquals(0.9f, Aria.of(leeds, f(cloud = 90), noon).veil, 0.001f)
        val fog = Aria.of(leeds, f(code = 45, cloud = 100, vis = 300.0), noon)
        assertTrue(fog.haze >= 0.7f)
    }

    @Test fun nightIsReadFromTheSunNotTheKeptForecast() {
        assertTrue(Aria.of(leeds, f(fetched = midnight), midnight).night)
    }

    @Test fun aStaleForecastUsesTheHourOnTheClockAndNoWind() {
        // Kept three hours: current readings no longer describe outside; 15:00's rain does
        val codes = IntArray(24) { if (it == 15) 63 else 0 }
        val at = Instant.parse("2026-12-17T15:10:00Z").toEpochMilli()
        val a = Aria.of(leeds, f(wind = 60.0, dir = 270, mm = 2.0, chance = 80, codes = codes), at)
        assertEquals(0f, a.wind, 0f)
        assertTrue(a.rain > 0.5f)
    }

    @Test fun injectionParses() {
        val a = Aria.parse("wind=50,dir=270,rain=3,cloud=80,night=1")!!
        assertEquals(1f, a.dx, 0.01f)
        assertTrue(a.rain > 0.8f)
        assertEquals(0.8f, a.veil, 0.001f)
        assertTrue(a.night)
    }
}
