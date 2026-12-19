package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SchiaritaTest {
    private val rainAt = 80

    /** Two days of hours; [wet] are the hours of rain, [near] hours given another chance. */
    private fun f(now: Int, wet: List<Int>, near: Map<Int, Int> = emptyMap(), snow: List<Int> = emptyList(),
                  hours: Int = 48, nowCode: Int? = null): Forecast {
        val rain = IntArray(hours) { near[it] ?: if (it in wet || it in snow) rainAt else 5 }
        val codes = IntArray(hours) { if (it in snow) 73 else if (it in wet) 61 else 2 }
        return Forecast(
            fetched = 0, nowTime = "2026-11-19T%02d:10".format(now), now = now,
            temp = 8.0, feels = 6.0, humidity = 80, code = nowCode ?: codes[now], isDay = true,
            wind = 10.0, windDir = 200, gusts = null, cloud = 20, visibility = null, uv = 1.0,
            hTime = List(hours) { "2026-11-%02dT%02d:00".format(19 + it / 24, it % 24) }, hTemp = DoubleArray(hours) { 5.0 },
            hCode = codes, hRain = rain, hPrecip = DoubleArray(hours) { if (it in wet || it in snow) 1.0 else 0.0 },
            hDay = BooleanArray(hours) { it % 24 in 8..15 },
            dDate = listOf("2026-11-19", "2026-11-20"), dCode = intArrayOf(61, 61), dMax = doubleArrayOf(10.0, 10.0), dMin = doubleArrayOf(4.0, 4.0),
            dRain = intArrayOf(80, 80), dPrecip = doubleArrayOf(4.0, 4.0), dRise = listOf("2026-11-19T07:41", "2026-11-20T07:43"),
            dSet = listOf("2026-11-19T16:02", "2026-11-20T16:01"), dUv = doubleArrayOf(1.0, 1.0), aqi = null, offset = 0,
        )
    }
    private fun words(f: Forecast, held: Schiarita.Held? = null) = Schiarita.gap(f, held)?.let { Schiarita.lines(f, it).first() }

    @Test fun theCardsOwnDay() {
        val d = f(9, listOf(10, 11, 16, 17, 18, 19))
        assertEquals("Rain from 10:00", Weather.verdict(d))
        assertEquals("Dry 12:00 to 16:00, between the rain", words(d))
    }

    @Test fun drySteadyAndOneSpellSayNothing() {
        assertNull(words(f(9, emptyList())))
        assertNull(words(f(9, (9..30).toList())))
        assertNull(words(f(9, listOf(14, 15, 16))))
        assertNull(words(f(9, listOf(9, 10, 11))))
    }

    @Test fun anHourIsTooShort() = assertNull(words(f(9, listOf(10, 11, 13, 14))))

    @Test fun rainingNow() {
        val d = f(9, listOf(9, 10, 14, 15))
        assertEquals("Rain easing by 11:00", Weather.verdict(d))
        assertEquals("Dry 11:00 to 14:00, between the rain", words(d))
    }

    @Test fun threeSpellsNameTheLongerDaylightGap() =
        assertEquals("Dry 13:00 to 16:00, between the rain", words(f(8, listOf(9, 12, 16, 17))))

    @Test fun daylightWinsOverALongerDarkGap() =
        assertEquals("Dry 13:00 to 15:00, between the rain", words(f(12, listOf(12, 15, 16, 22))))

    @Test fun staysNamedInsideItToItsLastHour() {
        val wet = listOf(10, 11, 16, 17)
        for (h in 9..15) assertEquals("at $h", "Dry 12:00 to 16:00, between the rain", words(f(h, wet)))
        assertNull(words(f(16, wet)))
    }

    @Test fun rainLongAgoIsNotTheOtherSide() = assertNull(words(f(9, listOf(2, 3, 16, 17))))

    @Test fun beyondTheGlanceSaysNothing() = assertNull(words(f(6, listOf(7, 8, 19, 20))))

    @Test fun nearTheLimitReadsMostlyDry() {
        assertEquals("Mostly dry 12:00 to 16:00, between the rain", words(f(9, listOf(10, 11, 16), mapOf(14 to 25))))
        // 30% is not dry at all: the run stops there
        assertEquals("Dry 12:00 to 14:00, between the rain", words(f(9, listOf(10, 11, 16), mapOf(14 to 30))))
    }

    @Test fun onceMostlyDryItNeedsARealImprovement() {
        val a = f(9, listOf(10, 11, 16), mapOf(14 to 21)); val g = Schiarita.gap(a)!!
        val held = Schiarita.hold(a, g)
        assertTrue(Schiarita.gap(f(9, listOf(10, 11, 16), mapOf(14 to 18)), held)!!.mostly)
        assertFalse(Schiarita.gap(f(9, listOf(10, 11, 16), mapOf(14 to 10)), held)!!.mostly)
    }

    @Test fun aNamedGapIsKeptWhenABetterOneComesIntoView() {
        val wet = listOf(5, 8, 9, 10, 16, 17)          // 06–08 dark, 11–16 daylight, in view from 04:00
        val early = f(3, wet); val held = Schiarita.hold(early, Schiarita.gap(early)!!)
        assertEquals("Dry 06:00 to 08:00, between the rain", words(early))
        assertEquals("Dry 11:00 to 16:00, between the rain", words(f(4, wet)))
        assertEquals("Dry 06:00 to 08:00, between the rain", words(f(4, wet), held))
        assertEquals("Dry 11:00 to 16:00, between the rain", words(f(8, wet), held))
    }

    @Test fun aNewForecastMovesOrClosesIt() {
        val a = f(9, listOf(10, 11, 16, 17)); val held = Schiarita.hold(a, Schiarita.gap(a)!!)
        assertEquals("Dry 12:00 to 15:00, between the rain", words(f(9, listOf(10, 11, 15, 16)), held))
        assertNull(words(f(9, (10..17).toList()), held))
        // Inside it, the shower behind is revised away: the dry hours still stand, and only if held
        assertEquals("Dry 09:00 to 16:00, between the rain".substringAfter("to "), words(f(13, listOf(16, 17)), held)!!.substringAfter("to "))
        assertNull(words(f(13, listOf(16, 17))))
    }

    @Test fun pastDarkAndPastMidnight() {
        assertEquals("Dry 14:00 to 19:00, between the rain", words(f(12, listOf(13, 19, 20))))
        assertEquals("Dry 22:00 to 02:00, between the rain", words(f(20, listOf(21, 26, 27))))
        assertEquals("Dry 21:00 to midnight, between the rain", words(f(19, listOf(20, 24, 25))))
        assertEquals("Dry 02:00 to 05:00 tomorrow, between the rain", words(f(22, listOf(23, 24, 25, 29))))
        val g = Schiarita.gap(f(20, listOf(21, 26, 27)))!!
        assertEquals(22..24, g.on(0)); assertEquals(0..2, g.on(1)); assertNull(g.on(2))
    }

    @Test fun theForecastsEnd() {
        assertNull(words(f(20, listOf(21), hours = 24)))
        assertEquals("Dry 20:00 to 23:00, between the rain", words(f(18, listOf(19, 23), hours = 24)))
    }

    @Test fun snowIsCalledSnow() {
        assertEquals("Dry 12:00 to 15:00, between the snow", words(f(9, emptyList(), snow = listOf(10, 11, 15))))
        assertEquals("Dry 12:00 to 15:00, between the snow and the rain", words(f(9, listOf(15), snow = listOf(10, 11))))
    }

    @Test fun shorterFormsForNarrowColumns() {
        val d = f(9, listOf(10, 11, 16)); val l = Schiarita.lines(d, Schiarita.gap(d)!!)
        assertEquals(listOf("Dry 12:00 to 16:00, between the rain", "Dry 12:00 to 16:00", "Dry 12:00–16:00"), l)
    }

    @Test fun standInMakesTheCardsDay() {
        val s = Schiarita.standIn(f(3, emptyList()), "now=9;10-11:80,16-19:80")!!
        assertEquals("Dry 12:00 to 16:00, between the rain", words(s))
    }
}
