package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GiornoTest {
    private val dates = listOf("2026-12-19", "2026-12-20", "2026-12-21")
    private val nan = Double.NaN

    private fun week(wind: DoubleArray = doubleArrayOf(10.0, 20.0, 30.0)) = Forecast(
        fetched = 0, nowTime = "2026-12-19T18:10", now = 18,
        temp = 7.0, feels = 5.0, humidity = 90, code = 3, isDay = false,
        wind = 3.0, windDir = 135, gusts = null, cloud = 100, visibility = 900.0, uv = 0.0,
        hTime = List(72) { "${dates[it / 24]}T%02d:00".format(it % 24) }, hTemp = DoubleArray(72) { 5.0 },
        hCode = IntArray(72) { 3 }, hRain = IntArray(72) { if (it == 48 + 14) 95 else if (it == 3) 100 else 5 }, hPrecip = DoubleArray(72),
        hDay = BooleanArray(72) { it % 24 in 8..15 },
        dDate = dates, dCode = intArrayOf(61, 3, 63), dMax = doubleArrayOf(9.0, 8.0, 5.0), dMin = doubleArrayOf(5.0, 4.0, 2.0),
        dRain = intArrayOf(100, 33, 95), dPrecip = doubleArrayOf(3.3, 0.0, 6.4),
        dRise = dates.map { it + "T08:21" }, dSet = dates.map { it + "T15:46" }, dUv = doubleArrayOf(0.2, 0.2, 0.2),
        aqi = 45, offset = 0, dWind = wind, dGust = wind, dDir = wind,
        dFeelsMax = wind, dFeelsMin = wind, dAqi = doubleArrayOf(45.0, 55.0, nan),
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

    @Test fun rainPeaksOnItsOwnDay() {
        assertEquals("6.4 mm" to "Wettest around 14:00", Giorno.rain(week(), 2).let { it.first to it.second.first() })
        assertEquals("33%" to listOf("A trace at most"), Giorno.rain(week(), 1))
    }

    @Test fun airNeedsHalfADay() {
        val times = List(72) { "${dates[it / 24]}T%02d:00".format(it % 24) }
        val a = Giorno.airByDay(dates, times, DoubleArray(72) { if (it < 24) it.toDouble() else if (it < 34) 80.0 else nan })
        assertEquals(23.0, a[0], 0.0); assertTrue(a[1].isNaN()); assertTrue(a[2].isNaN())
    }
}
