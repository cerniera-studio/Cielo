package com.fergusonconsultancy.cielo

/**
 * Schiarita ("a bright spell; the sky clearing", 19 Dec 2026): on a day of broken rain, the dry hours
 * between two spells, named under the glance ("Dry 12:00 to 16:00, between the rain") and lit on the
 * day's curve. It takes the place of [Today.line], never a third line, and needs no new data.
 *
 * Pure arithmetic over the hours the [Forecast] already holds, so every choice can be tested:
 *  - rain on both sides, the two spells within one twelve-hour glance of each other;
 *  - at least two dry hours, dry by the test "easing by" uses: under 30% and no wet weather code;
 *  - a daylight gap wins over a dark one; then the one with most left in it; then the sooner;
 *  - the gap stays named while you are in it, until its last hour is over;
 *  - once named it is kept ([Gap.overlaps]) until a new forecast moves its hours or closes it.
 */
object Schiarita {

    /** Hours [from] until [to] (not included), as indices into the forecast's hourly arrays. */
    data class Gap(
        val from: Int, val to: Int,
        /** Some hour in it is near the limit, so the words say "Mostly dry". */
        val mostly: Boolean,
        /** What falls on each side of it: "rain", "snow". */
        val before: String, val after: String,
    ) {
        val hours get() = to - from
        fun overlaps(a: Int, b: Int) = from < b && a < to
        /** The part of it inside day [d], as hours of that day (0 to 24), or null. */
        fun on(d: Int): IntRange? {
            val a = maxOf(from, d * 24) - d * 24; val b = minOf(to, d * 24 + 24) - d * 24
            return if (b > a) a..b else null
        }
    }

    /** What was last named, in real time, so it can be found again in the next forecast. */
    data class Held(val from: Long, val to: Long, val mostly: Boolean)

    const val SHORTEST = 2
    /** The glance's own reach: twelve hours on from now. */
    const val GLANCE = 12
    /** An hour at this chance or more can still turn out wet: "Mostly dry". */
    const val NEAR = 20
    /** Having said "Mostly dry", every hour must fall under this before it says "Dry" again. */
    const val CLEAR = 15

    private fun wetCode(f: Forecast, i: Int) = Weather.wet(f.hCode.getOrElse(i) { 0 })

    fun dry(f: Forecast, i: Int) = f.hRain[i] < 30 && !wetCode(f, i)

    /** Rain as the rest of the glance counts it: [Today.wetHour], or a wet sky at 40% (the verdict's "raining now"). */
    fun wet(f: Forecast, i: Int) = Today.wetHour(f, i) || (f.hRain[i] >= 40 && (wetCode(f, i) || (i == f.now && Weather.wet(f.code))))

    private fun falling(f: Forecast, i: Int) =
        if (Weather.describe(f.hCode.getOrElse(i) { 0 }).second == Weather.Sky.SNOW) "snow" else "rain"

    /** The gap worth naming now, or null. [held] is what was named last for this place. */
    fun gap(f: Forecast, held: Held? = null): Gap? {
        val n = f.hRain.size
        val reach = minOf(f.now + GLANCE, n - 1)          // the last hour the glance looks at
        if (f.now !in 0..reach) return null
        val h0 = held?.let { f.hourAt(it.from) } ?: -1
        val h1 = held?.let { f.hourAt(it.to - 1) + 1 } ?: -1
        fun kept(a: Int, b: Int) = h0 >= 0 && h1 > h0 && a < h1 && h0 < b

        val found = mutableListOf<Gap>()
        var i = 0
        while (i <= reach) {
            if (!dry(f, i)) { i++; continue }
            val a = i
            while (i < n && dry(f, i)) i++
            val b = i
            if (b <= f.now || b - a < SHORTEST) continue
            val after = (b..reach).firstOrNull { wet(f, it) } ?: continue
            val before = (a - 1 downTo 0).firstOrNull { wet(f, it) }
            // Once inside a named gap, the shower behind it may have been revised away: it still stands
            if (before == null || after - before > GLANCE) { if (!(a <= f.now && kept(a, b))) continue }
            val top = (a until b).maxOf { f.hRain[it] }
            val was = held?.mostly == true && kept(a, b)
            found += Gap(a, b, top >= (if (was) CLEAR else NEAR), before?.let { falling(f, it) } ?: "rain", falling(f, after))
        }
        // No flicker: a gap already named is kept, whatever else has come into view
        found.firstOrNull { kept(it.from, it.to) }?.let { return it }
        fun left(g: Gap) = maxOf(g.from, f.now) until g.to
        fun light(g: Gap) = left(g).count { f.hDay.getOrElse(it) { true } }
        return found.maxWithOrNull(compareBy<Gap>({ light(it) >= SHORTEST }, { light(it) }, { left(it).count() }, { -it.from }))
    }

    fun hold(f: Forecast, g: Gap) = Held(f.epoch(g.from), f.epoch(g.from) + g.hours * 3_600_000L, g.mostly)

    /** The words, longest first: the narrowest column draws the longest form that fits. */
    fun lines(f: Forecast, g: Gap): List<String> {
        val dry = if (g.mostly) "Mostly dry" else "Dry"
        val a = f.hourOf(g.from)
        val b = if (g.to % 24 == 0) "midnight" else f.hourOf(g.to)
        val day = if (g.from >= 24) " tomorrow" else ""
        val between = if (g.before == g.after) "between the ${g.after}" else "between the ${g.before} and the ${g.after}"
        return listOf("$dry $a to $b$day, $between", "$dry $a to $b$day", "$dry $a–$b")
    }

    /** Changes whenever the words or the lit stretch would. */
    fun stamp(g: Gap) = "${g.from}-${g.to}${if (g.mostly) "~" else ""}"

    // ---- tests only (debug builds): an invented showery day over the real forecast ----

    /**
     * `--es showers "now=9;10-11:80,12-15:5,16-19:80"` gives today (and, past 23, tomorrow) those
     * chances by the hour, with the hours not named at 5%, and sets the clock to [now]. A third part,
     * `;vis=200`, lays fog (metres).
     */
    fun standIn(f: Forecast, spec: String): Forecast? = runCatching {
        val (clock, hours) = spec.split(';')
        val vis = spec.substringAfter(";vis=", "").toDoubleOrNull() ?: f.visibility
        val now = clock.substringAfter("now=").trim().toInt()
        val rain = f.hRain.copyOf(); val code = f.hCode.copyOf(); val mm = f.hPrecip.copyOf()
        for (i in 0 until minOf(48, rain.size)) { rain[i] = 5; code[i] = 2; mm[i] = 0.0 }
        hours.split(',').forEach { part ->
            val (span, pc) = part.split(':')
            val a = span.substringBefore('-').trim().toInt(); val b = span.substringAfter('-').trim().toInt()
            for (i in a..b) { rain[i] = pc.trim().toInt(); val w = rain[i] >= 50; code[i] = if (w) 61 else 2; mm[i] = if (w) 0.8 else 0.0 }
        }
        Forecast(f.fetched, f.dDate[0] + "T%02d:10".format(now), now, f.hTemp[now], f.feels, f.humidity, code[now], f.hDay[now],
            f.wind, f.windDir, f.gusts, f.cloud, vis, f.uv, f.hTime, f.hTemp, code, rain, mm, f.hDay,
            f.dDate, f.dCode, f.dMax, f.dMin, f.dRain, f.dPrecip, f.dRise, f.dSet, f.dUv, f.aqi, f.offset, f.yTemp,
            f.dWind, f.dGust, f.dDir, f.dFeelsMax, f.dFeelsMin, f.dAqi)
    }.getOrNull()
}
