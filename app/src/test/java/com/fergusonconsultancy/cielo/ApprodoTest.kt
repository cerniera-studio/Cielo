package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ApprodoTest {
    private val london = ZoneId.of("Europe/London")
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, london).toInstant().toEpochMilli()

    @Test fun nearestHourRoundsToTheClosest() {
        val t0 = at(10, 0) / 1000
        val times = LongArray(72) { t0 + it * 3600L }
        assertEquals(14, Approdo.nearestHour(times, at(10, 14, 10)))
        assertEquals(15, Approdo.nearestHour(times, at(10, 14, 40)))
        assertEquals(33, Approdo.nearestHour(times, at(11, 9)))
    }

    @Test fun nearestHourOutsideTheForecastIsNone() {
        val t0 = at(10, 0) / 1000
        val times = LongArray(24) { t0 + it * 3600L }
        assertEquals(-1, Approdo.nearestHour(times, at(12, 9)))
        assertEquals(-1, Approdo.nearestHour(LongArray(0), at(10, 9)))
    }

    @Test fun shortPlaceTakesTheTownWithoutItsPostcode() {
        assertEquals("Leeds", Approdo.shortPlace("Deloitte, 1 City Square, Leeds LS1 2AL"))
        assertEquals("Manchester", Approdo.shortPlace("Deansgate, Manchester M3 2BW, UK"))
        assertEquals("Park Row", Approdo.shortPlace("Park Row"))
    }

    @Test fun dayWord() {
        assertEquals("", Approdo.dayWord(at(10, 18), at(10, 9), london))
        assertEquals("tomorrow", Approdo.dayWord(at(11, 9), at(10, 21), london))
    }

    @Test fun anEventBelongsToItsOwnDayOnly() {
        assertEquals(true, Approdo.isOn(at(20, 12), "2026-12-20", london))
        assertEquals(false, Approdo.isOn(at(20, 12), "2026-12-19", london))
        assertEquals(false, Approdo.isOn(at(20, 12), "2026-12-24", london))
        assertEquals(true, Approdo.isOn(at(20, 23, 59), "2026-12-20", london))
        assertEquals(false, Approdo.isOn(at(21, 0), "2026-12-20", london))
        assertEquals(false, Approdo.isOn(at(20, 12), null, london))
    }

    @Test fun linesLongestFirst() {
        val l = Approdo.lines("Manchester", "", "14:00", "9°", "Light rain", 70)
        assertEquals("Manchester at 14:00 · 9°, light rain, 70% chance", l[0])
        assertEquals("Manchester at 14:00 · 9°, light rain", l[1])
        assertEquals("Manchester at 14:00 · 9°", l[2])
        assertEquals(2, Approdo.lines("York", "tomorrow", "09:00", "4°", "Clear", 5).size)
        assertEquals("York tomorrow at 09:00 · 4°, clear", Approdo.lines("York", "tomorrow", "09:00", "4°", "Clear", 5)[0])
    }
}
