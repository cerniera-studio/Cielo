package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GiornoTest {
    private val dates = listOf("2026-12-19", "2026-12-20", "2026-12-21")
    private val nan = Double.NaN

    private fun week(
        wind: DoubleArray = doubleArrayOf(10.0, 20.0, 30.0), feels: Double = 5.0, visibility: Double = 900.0,
        dCode: IntArray = intArrayOf(61, 3, 63), dRain: IntArray = intArrayOf(100, 33, 95), dPrecip: DoubleArray = doubleArrayOf(3.3, 0.0, 6.4),
        feelsMax: DoubleArray = wind, feelsMin: DoubleArray = wind,
    ) = Forecast(
        fetched = 0, nowTime = "2026-12-19T18:10", now = 18,
        temp = 7.0, feels = feels, humidity = 90, code = 3, isDay = false,
        wind = 3.0, windDir = 135, gusts = null, cloud = 100, visibility = visibility, uv = 0.0,
        hTime = List(72) { "${dates[it / 24]}T%02d:00".format(it % 24) }, hTemp = DoubleArray(72) { 5.0 },
        hCode = IntArray(72) { 3 }, hRain = IntArray(72) { if (it == 48 + 14) 95 else if (it == 3) 100 else 5 }, hPrecip = DoubleArray(72),
        hDay = BooleanArray(72) { it % 24 in 8..15 },
        dDate = dates, dCode = dCode, dMax = doubleArrayOf(9.0, 8.0, 5.0), dMin = doubleArrayOf(5.0, 4.0, 2.0),
        dRain = dRain, dPrecip = dPrecip,
        dRise = dates.map { it + "T08:21" }, dSet = dates.map { it + "T15:46" }, dUv = doubleArrayOf(0.2, 0.2, 0.2),
        aqi = 45, offset = 0, dWind = wind, dGust = wind, dDir = wind,
        dFeelsMax = feelsMax, dFeelsMin = feelsMin, dAqi = doubleArrayOf(45.0, 55.0, nan),
    )

    @Test fun todayKeepsItsReadings() {
        assertEquals(listOf(Tile.WIND, Tile.SUN, Tile.FEELS, Tile.RAIN, Tile.AIR, Tile.VIS), Giorno.tiles(week(), 0, Today.Lead.PLAIN))
        assertEquals("NOW", Giorno.heading(week(), 0))
        assertEquals("3.3 mm" to "Wettest around 03:00", Giorno.rain(week(), 0).let { it.first to it.second.first() })
    }

    @Test fun aComingDayShowsOnlyWhatIsForecastForIt() {
        val f = week()
        assertEquals(listOf(Tile.WIND, Tile.SUN, Tile.FEELS, Tile.RAIN, Tile.AIR), Giorno.tiles(f, 1, Today.Lead.RAIN))
        assertEquals(listOf(Tile.WIND, Tile.SUN, Tile.FEELS, Tile.RAIN), Giorno.tiles(f, 2, Today.Lead.RAIN))
        assertEquals("TOMORROW", Giorno.heading(f, 1)); assertEquals("MONDAY", Giorno.heading(f, 2))
    }

    @Test fun aForecastKeptBeforeGiornoStillReads() {
        assertEquals(listOf(Tile.SUN, Tile.RAIN, Tile.AIR), Giorno.tiles(week(DoubleArray(0)), 1, Today.Lead.PLAIN))
    }

    @Test fun whatStandsOutComesFirst() {
        // Today: rain falling or due leads, then the fog; the everyday readings follow
        assertEquals(listOf(Tile.RAIN, Tile.VIS, Tile.WIND, Tile.SUN, Tile.FEELS, Tile.AIR), Giorno.ranked(week(), 0, Today.Lead.PLAIN))
        // Tomorrow: a 33% chance is still rain that day; feels-like runs well apart from the air
        assertEquals(listOf(Tile.RAIN, Tile.FEELS, Tile.WIND, Tile.SUN, Tile.AIR), Giorno.ranked(week(), 1, Today.Lead.RAIN))
        // A gusty day puts the wind straight after the rain
        val gusty = week(doubleArrayOf(10.0, 20.0, 70.0))
        assertEquals(Tile.WIND, Giorno.ranked(gusty, 2, Today.Lead.PLAIN)[1])
    }

    @Test fun aQuietDayFallsBackToWindAndFeels() {
        fun dry(code: IntArray) = week(feels = 6.0, visibility = 20_000.0, dCode = code, dRain = intArrayOf(0, 0, 0), dPrecip = doubleArrayOf(0.0, 0.0, 0.0),
            feelsMax = doubleArrayOf(9.0, 8.0, 5.0), feelsMin = doubleArrayOf(5.0, 4.0, 2.0))
        val dry = dry(intArrayOf(3, 3, 3))
        assertEquals(listOf(Tile.WIND, Tile.FEELS), Giorno.ranked(dry, 0, Today.Lead.PLAIN).take(2))
        // A bright day: the sun leads, then wind
        assertEquals(listOf(Tile.SUN, Tile.WIND), Giorno.ranked(dry, 0, Today.Lead.LIGHT).take(2))
        val clear = dry(intArrayOf(3, 0, 3))
        assertEquals(listOf(Tile.SUN, Tile.WIND), Giorno.ranked(clear, 1, Today.Lead.PLAIN).take(2))
    }

    @Test fun rainPeaksOnItsOwnDay() {
        assertEquals("6.4 mm" to "Wettest around 14:00", Giorno.rain(week(), 2).let { it.first to it.second.first() })
        assertEquals("33%" to listOf("A trace at most", "A trace"), Giorno.rain(week(), 1))
    }

    @Test fun airNeedsHalfADay() {
        val times = List(72) { "${dates[it / 24]}T%02d:00".format(it % 24) }
        val a = Giorno.airByDay(dates, times, DoubleArray(72) { if (it < 24) it.toDouble() else if (it < 34) 80.0 else nan })
        assertEquals(23.0, a[0], 0.0); assertTrue(a[1].isNaN()); assertTrue(a[2].isNaN())
    }
}
