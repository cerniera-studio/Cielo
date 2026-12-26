package com.fergusonconsultancy.cielo

import android.location.Address

/**
 * The village, town or city a fix is in (Mechack, 26 Dec 2026: "the nearest Village, Town or City").
 * Never a district of one, and the county only when there is nothing else.
 *
 * What Android's lookup really gives in Britain, probed at 20 places that day:
 * - a village or town in its own right is the `locality` (Scholes, Haworth, Morley);
 * - a city's district is only a `subLocality` (Chapel Allerton, Headingley, Didsbury), and "Leeds"
 *   is then the tenth answer, or none at all, but always in the written line: "Leeds LS7 4AD, UK".
 */
object Town {
    /** How many answers to ask for: the city itself is often the last of ten. */
    const val ANSWERS = 10

    /** One answer, nearest first. */
    class Spot(val locality: String?, val district: String?, val county: String?, val region: String?,
               val postcode: String?, val country: String?, val line: String)

    fun spot(a: Address) = Spot(a.locality, a.subLocality, a.subAdminArea, a.adminArea, a.postalCode, a.countryCode,
        if (a.maxAddressLineIndex >= 0) a.getAddressLine(0).orEmpty() else "")

    /**
     * [keep] is the name already saved, when the phone hasn't moved: it stands through an empty
     * answer, but a county that was saved gives way as soon as anything better is known.
     */
    fun name(near: List<Spot>, keep: String?): String {
        val counties = near.flatMap { listOfNotNull(it.county, it.region) }.toSet()
        return near.firstNotNullOfOrNull { s -> s.locality?.takeIf { it.isNotBlank() && !council(s) } }
            ?: near.firstNotNullOfOrNull { postTown(it) }
            ?: keep?.takeIf { it !in counties }
            ?: near.firstNotNullOfOrNull { s -> s.district?.takeIf { it.isNotBlank() } }
            ?: near.firstNotNullOfOrNull { it.county } ?: keep ?: "Here"
    }

    /** A council's area rather than a place: "City of Leeds", "London Borough of Camden". Britain only. */
    private fun council(s: Spot) = s.country == "GB" && COUNCIL.containsMatchIn(s.locality.orEmpty())
    private val COUNCIL = Regex("^(City|County|District|(\\w+ )?Borough) of ", RegexOption.IGNORE_CASE)

    /** The town a British address is posted to: the words straight before its postcode. */
    private fun postTown(s: Spot): String? {
        val code = s.postcode?.takeIf { it.isNotBlank() && s.country == "GB" } ?: return null
        return s.line.split(',').map { it.trim() }.firstOrNull { it.endsWith(" $code") }?.removeSuffix(code)?.trim()?.takeIf { it.isNotEmpty() }
    }
}
