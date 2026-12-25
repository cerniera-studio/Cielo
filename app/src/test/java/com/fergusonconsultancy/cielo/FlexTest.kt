package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlexTest {
    private val ground = 0xFF0E1311.toInt()
    private val ivory = 0xFFF6F1E6.toInt()
    private val muted = 0xFF96A098.toInt()

    @Test fun onlyAGlassWithRoomOnBothHalves() {
        assertTrue(Flex.fits(896f, 398f, 370f))     // the Fold's main screen turned, with a taskbar
        assertTrue(Flex.fits(701f, 390f, 360f))     // a narrower foldable
        assertTrue(Flex.fits(701f, 306f, 360f))     // the least that keeps the tiles off the header
        assertFalse(Flex.fits(701f, 305f, 360f))
        assertFalse(Flex.fits(411f, 440f, 440f))    // a flip phone, or a narrow split
        assertFalse(Flex.fits(960f, 180f, 180f))    // a short, wide glass
    }

    @Test fun threeTilesOnlyWhereEachKeepsItsWidth() {
        assertEquals(3, Flex.across(398f))
        assertEquals(2, Flex.across(300f))
    }

    @Test fun quietPrintIsLiftedOnlyAsFarAsItMustBe() {
        assertEquals(muted, Flex.legible(muted, ivory, ground))
        for (a in 0..40) {
            val under = mix(ground, 0xFFF0E2C2.toInt(), a / 100f)
            if (Flex.contrast(ivory, under) >= 4.5) assertTrue(Flex.contrast(Flex.legible(muted, ivory, under), under) >= 4.5)
        }
    }

    @Test fun theLightFallsSmoothlyToNothing() {
        val at = floatArrayOf(0f, 0.32f, 0.62f, 1f); val v = floatArrayOf(1f, 0.6f, 0.2f, 0f)
        assertEquals(1f, Flex.along(0f, at, v), 1e-4f)
        assertEquals(0.8f, Flex.along(0.16f, at, v), 1e-4f)
        assertEquals(0f, Flex.along(1.4f, at, v), 1e-4f)
    }
}
