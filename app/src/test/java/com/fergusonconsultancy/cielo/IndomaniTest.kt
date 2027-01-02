package com.fergusonconsultancy.cielo

import com.cerniera.kit.Coro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.random.Random

class IndomaniTest {
    private val units = Units(false, "mph")
    private val hour = 3_600_000L

    /** Two days, sunrise 08:23 and sunset 15:56 both; [rain] and [code] by hour of tomorrow. */
    private fun f(clock: String = "17:00", rain: Map<Int, Int> = emptyMap(), code: Map<Int, Int> = emptyMap(), base: Int = 2, offset: Int = 0,
                  temp: (Int) -> Double = { 5.0 }, high: Double = 5.0, set: String = "2027-01-02T15:56", rise: String = "2027-01-02T08:23",
                  rise1: String = "2027-01-03T08:23", set1: String = "2027-01-03T15:57", size: Int = 48): Forecast {
        val t = "2027-01-02T$clock"
        val now = clock.take(2).toInt()
        val codes = IntArray(size) { i -> code[i - 24] ?: if ((rain[i - 24] ?: 0) >= 50) 61 else base }
        return Forecast(
            fetched = LocalDateTime.parse(t).toEpochSecond(ZoneOffset.ofTotalSeconds(offset)) * 1000, nowTime = t, now = now,
            temp = 5.0, feels = 3.0, humidity = 80, code = 2, isDay = false, wind = 10.0, windDir = 200, gusts = null, cloud = 20, visibility = null, uv = 0.0,
            hTime = List(size) { "2027-01-%02dT%02d:00".format(2 + it / 24, it % 24) }, hTemp = DoubleArray(size) { temp(it - 24) },
            hCode = codes, hRain = IntArray(size) { rain[it - 24] ?: 5 }, hPrecip = DoubleArray(size),
            hDay = BooleanArray(size) { it % 24 in 9..15 },
            dDate = listOf("2027-01-02", "2027-01-03"), dCode = intArrayOf(2, 2), dMax = doubleArrayOf(9.0, high), dMin = doubleArrayOf(1.0, 1.0),
            dRain = intArrayOf(5, 5), dPrecip = doubleArrayOf(0.0, 0.0), dRise = listOf(rise, rise1), dSet = listOf(set, set1),
            dUv = doubleArrayOf(0.0, 0.0), aqi = null, offset = offset,
        )
    }
    private fun line(f: Forecast) = Indomani.day(f)?.let { Indomani.lines(it, units).first() }
    private fun at(f: Forecast, minutes: Int = 0) = Indomani.at(f, f.fetched + minutes * 60_000L)

    // ---- when ----

    @Test fun fromSunsetToTheMinute() {
        val before = f("15:45")
        assertNull(at(before)); assertNull(at(before, 10)); assertNotNull(at(before, 11))
    }

    @Test fun neverInTheMorningOrAfterMidnight() {
        assertNull(at(f("07:00"))); assertNull(at(f("12:00")))
        assertNotNull(at(f("23:45"), 14)); assertNull(at(f("23:45"), 15))
    }

    @Test fun theFetchGivesTheMinuteWithinTheQuarterHour() {
        val a = f("15:45")
        val b = Forecast(a.fetched + 12 * 60_000L, a.nowTime, a.now, a.temp, a.feels, a.humidity, a.code, a.isDay, a.wind, a.windDir, a.gusts, a.cloud,
            a.visibility, a.uv, a.hTime, a.hTemp, a.hCode, a.hRain, a.hPrecip, a.hDay, a.dDate, a.dCode, a.dMax, a.dMin, a.dRain, a.dPrecip,
            a.dRise, a.dSet, a.dUv, a.aqi, a.offset)
        assertEquals(15 * 60 + 57, Indomani.minute(b, b.fetched)); assertNotNull(at(b))
    }

    @Test fun thePlacesOwnClock() {
        // Half past five in Sydney is half past six in the morning in Leeds: the place's sunset counts
        listOf(39_600, -18_000, 20_700).forEach { o -> assertNotNull(at(f("17:30", offset = o))); assertNull(at(f("14:30", offset = o))) }
    }

    @Test fun anOldForecastSaysNothing() { assertNotNull(at(f("16:00"), 360)); assertNull(at(f("16:00"), 361)) }

    @Test fun noSunsetNoLine() {
        assertNull(at(f("18:00", rise = "2027-01-02T00:00", set = "2027-01-02T00:00")))
        assertNull(at(f("23:00", rise = "2027-01-02T02:50", set = "2027-01-03T00:03")))
        assertNull(at(f("18:00", rise = "", set = "")))
        assertNull(line(f(rise1 = "2027-01-03T00:00", set1 = "2027-01-03T00:00")))
    }

    @Test fun aForecastThatStopsShortSaysNothing() = assertNull(line(f(size = 36)))

    // ---- what ----

    @Test fun theFamilysWords() {
        assertEquals("Tomorrow 5° · rain from 13:00", line(f(rain = mapOf(13 to 70))))
        assertEquals("Tomorrow 5° · rain likely from 13:00", line(f(rain = mapOf(13 to 69))))
        assertEquals("Tomorrow 5° · a chance of showers around 13:00", line(f(rain = mapOf(13 to 49))))
        assertEquals("Tomorrow 5° · dry, partly cloudy", line(f(rain = mapOf(13 to 29))))
        assertEquals("Tomorrow 5° · snow from 10:00", line(f(rain = mapOf(10 to 80), code = mapOf(10 to 73))))
    }

    @Test fun surerRainSpeaksFirst() = assertEquals("Tomorrow 5° · rain likely from 14:00", line(f(rain = mapOf(10 to 35, 14 to 55))))

    @Test fun onlyDaylightCounts() {
        assertEquals("Tomorrow 5° · dry, clear", line(f(rain = mapOf(3 to 90, 7 to 90, 16 to 90, 20 to 90), base = 0)))
        assertEquals("Tomorrow 8° · dry, overcast", line(f(base = 3, temp = { if (it == 1) 12.0 else if (it == 13) 8.0 else 4.0 }, high = 12.0)))
    }

    /** Lisbon, 2 Jan 2027: the warmest hour read 63° and the week's row 64°. */
    @Test fun theFigureIsTheWeeksOwnWhenItsByDay() =
        assertEquals("Tomorrow 9° · dry, partly cloudy", line(f(temp = { if (it == 14) 8.4 else 4.0 }, high = 8.6)))

    @Test fun rainThroughTheSunrise() {
        assertEquals("Tomorrow 5° · rain easing by 11:00", line(f(rain = (5..10).associateWith { 80 })))
        assertEquals("Tomorrow 5° · rain all day", line(f(rain = (5..20).associateWith { 80 })))
        // Not yet sure enough to speak of its ending
        assertEquals("Tomorrow 5° · rain likely from 08:00", line(f(rain = (5..10).associateWith { 60 })))
    }

    @Test fun shorterFormsKeepHowSureItIs() {
        fun l(p: Int) = Indomani.lines(Indomani.day(f(rain = mapOf(13 to p)))!!, Units(true, "mph"))
        assertEquals(listOf("Tomorrow 41° · a chance of showers around 13:00", "Tmrw 41° · a chance of showers around 13:00",
            "Tomorrow · a chance of showers around 13:00", "Tmrw · a chance of showers around 13:00",
            "Tomorrow 41° · a chance of showers", "Tomorrow · a chance of showers", "Tmrw · a chance of showers"), l(40))
        assertEquals("Tmrw · rain likely", l(60).last())
        assertEquals("Tmrw · dry", l(0).last())
    }

    /** The same hours read by Coro, which the widget, Momento and Sveglia follow, just before the daylight starts. */
    @Test fun neverPartsFromCoro() {
        val r = Random(20270102)
        val codes = intArrayOf(0, 1, 2, 3, 45, 51, 61, 65, 73, 80, 85, 95)
        repeat(50_000) {
            val day = (8..15).associateWith { if (r.nextInt(3) == 0) r.nextInt(101) else r.nextInt(35) }
            val d = f(rain = day, code = (8..15).associateWith { codes[r.nextInt(codes.size)] })
            val h = Coro.Hours(d.hTime, d.hRain, d.hPrecip, d.hCode, d.hDay, d.hCode[31], 31, 0, d.fetched)
            val said = Coro.glance(Coro.Hours(h.time, h.chance, h.mm, h.code, h.day, h.seen, h.seenAt, 0, h.epoch(31)), h.epoch(31))!!
            val mine = Indomani.day(d)!!.words
            if (said.wet) assertEquals(said.within, mine) else assertTrue(mine, mine.startsWith("dry"))
        }
    }
}
