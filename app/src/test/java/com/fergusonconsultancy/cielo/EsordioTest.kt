package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Esordio: units from the phone's region, and what a phone that already had Cielo keeps. */
class EsordioTest {
    private fun at(tag: String) = Locale.forLanguageTag(tag)
    private fun units(tag: String) = (if (Esordio.fahrenheit(at(tag))) "F" else "C") + " " + Esordio.wind(at(tag))

    @Test fun unitsFollowTheRegion() {
        assertEquals("C mph", units("en-GB"))
        assertEquals("F mph", units("en-US"))
        assertEquals("C kmh", units("fr-FR"))
        assertEquals("C kmh", units("en-IE"))
        assertEquals("C kmh", units("en-AU"))
        assertEquals("C kmh", units("en-CA"))
        assertEquals("C kmh", units("en-JM"))
    }

    @Test fun theRegionCountsNotTheLanguage() {
        assertEquals("F mph", units("es-US"))
        assertEquals("C mph", units("pl-GB"))
    }

    @Test fun thePhonesOwnTemperatureChoiceWins() {
        assertEquals("C mph", units("en-US-u-mu-celsius"))
        assertEquals("F mph", units("en-GB-u-mu-fahrenhe"))
    }

    @Test fun aPhoneWithNoRegionGetsMetric() = assertEquals("C kmh", units("en"))

    @Test fun aNewPhoneIsOwedNothingSoItAsks() = assertTrue(Esordio.owed(emptySet()).isEmpty())

    @Test fun aPhoneThatHadCieloKeepsLeedsAndItsUnits() {
        // Leeds was never written down, only its forecast
        assertEquals(setOf("places", "fahrenheit", "wind"), Esordio.owed(setOf("f_53.800,-1.549")))
        // What had been chosen is left as it is
        assertEquals(setOf("fahrenheit"), Esordio.owed(setOf("f_here", "places", "wind", "page")))
    }

    @Test fun onlyEverSettledOnce() {
        assertTrue(Esordio.owed(setOf(Esordio.MARK)).isEmpty())
        assertFalse("places" in Esordio.owed(setOf(Esordio.MARK, "f_53.800,-1.549")))
    }
}
