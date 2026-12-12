package com.fergusonconsultancy.cielo

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IeriTest {
    private fun flat(t: Double) = DoubleArray(24) { t }
    private fun shaped(base: Double, f: (Int) -> Double = { 0.0 }) = DoubleArray(24) { base + f(it) }

    @Test fun smallGapSaysNothing() {
        assertNull(Ieri.gap(flat(8.0), flat(10.4), 9))   // 2.4° rounds to 2
        assertNull(Ieri.gap(flat(8.0), DoubleArray(0), 9))
    }

    @Test fun wholeDayColderFromTheMorning() {
        val g = Ieri.gap(flat(6.0), flat(10.0), 8)!!
        assertEquals(listOf(Ieri.Part.MORNING, Ieri.Part.AFTERNOON, Ieri.Part.EVENING), g.parts)
        assertEquals("4° colder than yesterday all day", Ieri.lines(g, false)[0])
    }

    @Test fun afterNoonOnlyWhatIsLeftCounts() {
        // Colder all day, but by lunchtime the morning is over
        val g = Ieri.gap(flat(6.0), flat(10.0), 13)!!
        assertEquals("4° colder than yesterday this afternoon and evening", Ieri.lines(g, false)[0])
    }

    @Test fun oneMorningStandsAlone() {
        // A frosty morning, the afternoon and evening much as yesterday
        val today = shaped(8.0) { if (it in 6..11) -4.0 else 0.0 }
        val g = Ieri.gap(today, flat(8.0), 7)!!
        assertEquals(listOf(Ieri.Part.MORNING), g.parts)
        val l = Ieri.lines(g, false)
        assertEquals("4° colder than yesterday this morning", l[0])
        assertEquals("4° colder than yesterday", l[1])
        assertEquals("4° colder", l[2])
    }

    @Test fun warmerEvening() {
        val today = shaped(8.0) { if (it >= 18) 5.0 else 0.0 }
        val g = Ieri.gap(today, flat(8.0), 10)!!
        assertEquals("5° warmer than yesterday this evening", Ieri.lines(g, false)[0])
    }

    @Test fun oppositeWaysDoNotJoin() {
        // Colder this morning, warmer this afternoon: the stronger leads alone
        val today = shaped(8.0) { when (it) { in 6..11 -> -3.0; in 12..17 -> 5.0; else -> 0.0 } }
        val g = Ieri.gap(today, flat(8.0), 7)!!
        assertEquals(listOf(Ieri.Part.AFTERNOON), g.parts)
        assertEquals("5° warmer than yesterday this afternoon", Ieri.lines(g, false)[0])
    }

    @Test fun threeAndAHalfCountsBothWays() {
        assertEquals("3° colder", Ieri.lines(Ieri.gap(flat(7.5), flat(10.0), 9)!!, false)[2])
        assertEquals("3° warmer", Ieri.lines(Ieri.gap(flat(12.5), flat(10.0), 9)!!, false)[2])
    }

    @Test fun fahrenheitShowsTheSameGapInItsOwnDegrees() {
        val g = Ieri.gap(flat(6.0), flat(10.0), 20)!!
        assertEquals("7° colder than yesterday this evening", Ieri.lines(g, true)[0])
    }

    @Test fun missingHoursDoNotInventAGap() {
        // Yesterday's morning and afternoon missing: only the evening can be compared
        val y = DoubleArray(24) { if (it < 18) Double.NaN else 10.0 }
        assertEquals(listOf(Ieri.Part.EVENING), Ieri.gap(flat(5.0), y, 8)!!.parts)
    }

    // ---- the call: past_days=1 sets yesterday aside, everything else starts at today's midnight ----

    private fun json(pastDays: Int): JSONObject {
        val days = listOf("2026-12-11", "2026-12-12", "2026-12-13").drop(1 - pastDays)
        val times = days.flatMap { d -> (0 until 24).map { "%sT%02d:00".format(d, it) } }
        fun nums(f: (Int) -> Number) = JSONArray().apply { times.indices.forEach { put(f(it)) } }
        fun daily(f: (Int) -> Any) = JSONArray().apply { days.indices.forEach { put(f(it)) } }
        val off = 24 * pastDays
        return JSONObject()
            .put("current", JSONObject().put("time", "2026-12-12T09:15").put("temperature_2m", 6.0).put("weather_code", 3))
            .put("hourly", JSONObject().put("time", JSONArray(times))
                .put("temperature_2m", nums { it - off })      // today's midnight reads 0
                .put("weather_code", nums { 3 }).put("precipitation_probability", nums { if (it - off == 10) 60 else 0 })
                .put("precipitation", nums { 0.0 }).put("is_day", nums { 1 }))
            .put("daily", JSONObject().put("time", daily { days[it] })
                .put("weather_code", daily { 3 }).put("temperature_2m_max", daily { 10.0 + it - pastDays })
                .put("temperature_2m_min", daily { 2.0 }).put("precipitation_probability_max", daily { 0 })
                .put("precipitation_sum", daily { 0.0 }).put("sunrise", daily { days[it] + "T08:10" })
                .put("sunset", daily { days[it] + "T15:50" }).put("uv_index_max", daily { 0.5 }))
            .put("utc_offset_seconds", 0)
    }

    @Test fun parseSetsYesterdayAside() {
        val f = Weather.parse(json(1))
        assertEquals(24, f.yTemp.size)
        assertEquals(-24.0, f.yTemp[0], 0.0)
        assertEquals("2026-12-12T00:00", f.hTime[0])
        assertEquals(0.0, f.hTemp[0], 0.0)
        assertEquals(9, f.now)
        assertEquals(60, f.hRain[10])
        assertEquals("2026-12-12", f.dDate[0])
        assertEquals(10.0, f.dMax[0], 0.0)
        assertEquals(2, f.days)
    }

    @Test fun aForecastKeptBeforeIeriStillReads() {
        val f = Weather.parse(json(0))
        assertEquals(0, f.yTemp.size)
        assertEquals("2026-12-12T00:00", f.hTime[0])
        assertEquals(9, f.now)
        assertArrayEquals(DoubleArray(24) { it.toDouble() }, f.dayTemps(0), 0.0)
    }
}
