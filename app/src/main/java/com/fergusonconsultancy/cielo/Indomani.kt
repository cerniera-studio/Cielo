package com.fergusonconsultancy.cielo

import java.util.Locale

/**
 * Indomani ("tomorrow", 2 Jan 2027). Mechack: "from sunset, Cielo adds one line with tomorrow's
 * daytime weather, using the same wording the other apps already share."
 *
 * Once today's sun is down the useful question is tomorrow's, so one line joins the glance:
 * "Tomorrow 9° · rain likely from 13:00". It stands from the place's own sunset until its midnight,
 * when tomorrow becomes today and the glance takes over.
 *
 *  - Daytime is tomorrow's sunrise to sunset. The figure is the day's high, as the week has it,
 *    unless that falls in the dark: then the warmest daylight hour, since a mild midnight is no use at noon.
 *  - The words are the family's (the glance, Coro in the Kit, Accordo in Sveglia): "rain from" at 70%,
 *    "rain likely from" at 50%, "a chance of showers around" at 30%, dry below; the surer rain speaks
 *    before an earlier, lesser chance; snow is named as snow. If the glance changes, change this too:
 *    IndomaniTest holds it against Coro.
 *  - Rain already falling through the sunrise says when it eases, as the glance does, or "all day".
 *  - A forecast over six hours old says nothing: better silent than wrong.
 *
 * Pure arithmetic over the hours the [Forecast] already holds, so every choice can be tested.
 */
object Indomani {

    /** Tomorrow's daylight: its warmest hour (°C), its [sky] for the glyph, and the [words] for it. */
    data class Day(val high: Double, val sky: Weather.Sky, val words: String) {
        /** The words without their hour, for the narrowest column: how sure it is never goes. */
        val brief get() = words.replace(HOUR, "")
    }

    private val HOUR = Regex(" (from|around|by) \\d\\d:\\d\\d$")
    private const val FRESH = 6 * 3_600_000L

    /**
     * Minutes since the forecast's own midnight at the instant [at], past 1440 once its today is over.
     * The observed time is a quarter hour's start, so the fetch itself gives the exact minute when the two agree.
     */
    fun minute(f: Forecast, at: Long): Int {
        val seen = f.minutes(f.nowTime)
        if (seen < 0) return -1
        val fetched = Math.floorMod(f.fetched / 60_000 + f.offset / 60, 1440L).toInt()
        return (if (fetched - seen in 0..15) fetched else seen) + ((at - f.fetched).coerceAtLeast(0) / 60_000).toInt()
    }

    /** What to say at the instant [at], or null: the sun still up, past midnight, or nothing sure to go on. */
    fun at(f: Forecast, at: Long): Day? {
        if (at - f.fetched > FRESH) return null
        val rise = f.minutes(f.dRise.getOrElse(0) { "" }); val set = f.minutes(f.dSet.getOrElse(0) { "" })
        // No sunset today, or one after midnight (far north): there is no evening to speak from
        if (rise < 0 || set <= rise) return null
        return if (minute(f, at) in set until 1440) day(f) else null
    }

    /** The hours of tomorrow's daylight, as indices into the hourly arrays; empty without them. */
    fun hours(f: Forecast): IntRange {
        val rise = f.minutes(f.dRise.getOrElse(1) { "" }); val set = f.minutes(f.dSet.getOrElse(1) { "" })
        if (rise < 0 || set <= rise) return IntRange.EMPTY
        val r = 24 + rise / 60..24 + (set - 1) / 60
        return if (r.last < minOf(f.hRain.size, f.hCode.size, f.hTemp.size)) r else IntRange.EMPTY
    }

    fun day(f: Forecast): Day? {
        val day = hours(f)
        val warmest = day.map { f.hTemp[it] }.filter { !it.isNaN() }.maxOrNull() ?: return null
        // When the whole day's warmest hour is in daylight, its high as the week gives it (finer than the
        // hours, so up to a degree more): the line and tomorrow's row never differ for no reason
        val all = (24 until minOf(48, f.hTemp.size)).map { f.hTemp[it] }.filter { !it.isNaN() }.max()
        val high = f.dMax.getOrNull(1)?.takeIf { !it.isNaN() && warmest >= all } ?: warmest
        val snow = day.any { Weather.describe(f.hCode[it]).second == Weather.Sky.SNOW && f.hRain[it] >= 40 }
        val word = if (snow) "snow" else "rain"
        val wetSky = if (snow) Weather.Sky.SNOW else Weather.Sky.RAIN
        // The sky most of the day has; where two share it, the heavier. Wet codes only when nothing else is there
        val most = (day.filter { !Weather.wet(f.hCode[it]) }.ifEmpty { day.toList() }).groupingBy { f.hCode[it] }.eachCount()
            .entries.maxWith(compareBy({ it.value }, { it.key })).key

        val a = day.first
        if (Weather.wet(f.hCode[a]) && f.hRain[a] >= 70 && f.hRain[a - 1] >= 50) {
            val dry = (a + 1..day.last).firstOrNull { f.hRain[it] < 30 && !Weather.wet(f.hCode[it]) }
            return Day(high, wetSky, if (dry == null) "$word all day" else "$word easing by ${f.hourOf(dry)}")
        }
        val likely = day.firstOrNull { f.hRain[it] >= 50 }
        if (likely != null) return Day(high, wetSky, (if (f.hRain[likely] >= 70) "$word from " else "$word likely from ") + f.hourOf(likely))
        val sky = Weather.describe(most)
        val chance = day.firstOrNull { f.hRain[it] >= 30 }
        if (chance != null) return Day(high, sky.second, "a chance of showers around ${f.hourOf(chance)}")
        return Day(high, sky.second, if (Weather.wet(most)) "dry" else "dry, ${sky.first.lowercase(Locale.UK)}")
    }

    /** The line, longest first: the narrowest column draws the longest form that fits whole. */
    fun lines(d: Day, units: Units): List<String> {
        val t = units.t(d.high)
        val brief = if (d.words.startsWith("dry")) "dry" else d.brief
        // The hour matters more than the figure, which the week has too; "Tmrw" is the week's own short form
        return listOf("Tomorrow $t · ${d.words}", "Tmrw $t · ${d.words}", "Tomorrow · ${d.words}", "Tmrw · ${d.words}",
            "Tomorrow $t · $brief", "Tomorrow · $brief", "Tmrw · $brief").distinct()
    }
}
