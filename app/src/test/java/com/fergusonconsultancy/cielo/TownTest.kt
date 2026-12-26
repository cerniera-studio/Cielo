package com.fergusonconsultancy.cielo

import org.junit.Assert.assertEquals
import org.junit.Test

/** The village, town or city, from answers Android's own lookup gave on 26 Dec 2026. */
class TownTest {
    private fun s(loc: String?, sub: String?, line: String, code: String? = null, county: String? = "West Yorkshire", region: String? = "England", cc: String = "GB") =
        Town.Spot(loc, sub, county, region, code, cc, line)

    private val chapelAllerton = listOf(
        s(null, "Chapel Allerton", "The Old Police Station, Chapel Allerton, Leeds, UK"),
        s(null, "Chapel Allerton", "110 Harrogate Rd, Chapel Allerton, Leeds LS7 4NY, UK", "LS7 4NY"),
        s(null, null, "Leeds LS7, UK", "LS7"), s("Leeds", null, "Leeds, UK"))

    @Test fun aDistrictIsItsCity() {
        assertEquals("Leeds", Town.name(chapelAllerton, null))
        // Without the city's own answer, the written address has it
        assertEquals("Leeds", Town.name(chapelAllerton.dropLast(1), null))
        assertEquals("Leeds", Town.name(chapelAllerton.take(2), null))
        assertEquals("Manchester", Town.name(listOf(s(null, "Didsbury", "11 School Ln, Didsbury, Manchester M20 6SA, UK", "M20 6SA", "Greater Manchester")), null))
    }

    @Test fun aSavedCountyGivesWay() {
        assertEquals("Leeds", Town.name(listOf(s(null, null, "16 Brandon Way Cres, Leeds LS7 4AD, UK", "LS7 4AD")), "West Yorkshire"))
        assertEquals("Leeds", Town.name(chapelAllerton, "West Yorkshire"))
    }

    @Test fun aVillageOrTownKeepsItsOwnName() {
        assertEquals("Scholes", Town.name(listOf(s("Scholes", null, "8 Milton Dr, Scholes, Leeds LS15 4BS, UK", "LS15 4BS")), null))
        assertEquals("Haworth", Town.name(listOf(s("Haworth", null, "18 Changegate, Haworth, Keighley BD22 8DY, UK", "BD22 8DY")), null))
        assertEquals("Wetherby", Town.name(listOf(s(null, null, "9 The Shambles, Wetherby LS22 6NG, UK", "LS22 6NG"), s("Wetherby", null, "Wetherby, UK")), null))
        // The nearest address names only the post town; the village is the next answer
        assertEquals("Harewood", Town.name(listOf(s(null, null, "Sandy Gate, Leeds LS17 9LR, UK", "LS17 9LR"),
            s("Harewood", null, "Harewood, Leeds LS17 9LF, UK", "LS17 9LF"), s("City of Leeds", null, "City of Leeds, UK")), null))
    }

    @Test fun aCouncilIsNotAPlace() {
        assertEquals("London", Town.name(listOf(s("London Borough of Camden", null, "London Borough of Camden, London, UK", null, "Greater London"),
            s(null, null, "8 Parkway, London NW1 7AA, UK", "NW1 7AA", "Greater London")), null))
    }

    @Test fun abroad() {
        assertEquals("Paris", Town.name(listOf(s("Paris", null, "35 Rue du Chevalier de la Barre, 75018 Paris, France", "75018", "Paris", "Île-de-France", "FR")), null))
        assertEquals("Brooklyn", Town.name(listOf(s(null, "Brooklyn", "1438 Atlantic Ave, Brooklyn, NY 11216, USA", "11216", "Kings County", "New York", "US")), null))
    }

    @Test fun nothingBetter() {
        assertEquals("Leeds", Town.name(emptyList(), "Leeds"))
        assertEquals("West Yorkshire", Town.name(emptyList(), "West Yorkshire"))
        assertEquals("West Yorkshire", Town.name(listOf(s(null, null, "West Yorkshire, UK")), "West Yorkshire"))
        assertEquals("Leeds", Town.name(listOf(s(null, null, "West Yorkshire, UK")), "Leeds"))
        assertEquals("Here", Town.name(emptyList(), null))
    }
}
