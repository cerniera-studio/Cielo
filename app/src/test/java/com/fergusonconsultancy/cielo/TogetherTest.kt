package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Job 59: a slow air quality service never holds back a forecast already in hand. */
class TogetherTest {
    private fun took(work: () -> Unit): Long { val t = System.nanoTime(); work(); return (System.nanoTime() - t) / 1_000_000 }

    @Test fun bothAtOnce() {
        val ms = took { assertEquals("sky" to "air", Weather.together({ Thread.sleep(400); "sky" }, { Thread.sleep(400); "air" })) }
        assertTrue("$ms ms", ms < 750)
    }

    @Test fun lateAirIsLeftBehind() {
        val ms = took { val (s, a) = Weather.together({ "sky" }, { Thread.sleep(10_000); "air" }, grace = 200); assertEquals("sky", s); assertNull(a) }
        assertTrue("$ms ms", ms < 2_000)
    }

    @Test fun noAirIsNoFault() = assertEquals("sky" to null, Weather.together({ "sky" }, { throw IOException("down") }))

    @Test fun noSkyIsSaid() {
        try { Weather.together({ throw IOException("down") }, { "air" }); fail() } catch (e: IOException) { assertEquals("down", e.message) }
    }
}
