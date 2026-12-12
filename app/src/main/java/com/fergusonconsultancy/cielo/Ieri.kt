package com.fergusonconsultancy.cielo

import android.content.Context
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ieri ("yesterday", 12 Dec 2026): yesterday's temperature traced faintly under today's curve, and,
 * when today runs 3° or more apart from it, one line under the glance:
 * "4° colder than yesterday this morning".
 *
 * No extra request: Open-Meteo's past_days=1 returns yesterday's hours in the same call, and
 * [Weather.parse] keeps them apart from the forecast so every other index is unchanged.
 * Pure arithmetic over two days of 24 hours, so every choice can be tested.
 */
object Ieri {

    /** The parts of a day the line can name. The small hours count as morning still to come. */
    enum class Part(val from: Int, val to: Int, val words: String) {
        MORNING(6, 12, "morning"), AFTERNOON(12, 18, "afternoon"), EVENING(18, 24, "evening");
    }

    /** The gap the line speaks of: today minus yesterday in °C (signed), over [parts] (consecutive). */
    data class Gap(val celsius: Double, val parts: List<Part>) {
        val colder get() = celsius < 0
        /** Words for when: "this morning", "this afternoon and evening", "all day". */
        val span get() = when {
            parts.size == 3 -> "all day"
            parts.size == 2 -> "this ${parts[0].words} and ${parts[1].words}"
            else -> "this ${parts[0].words}"
        }
        /** Changes whenever the line would read differently (the layout is cached on it). */
        val stamp get() = "${celsius.roundToInt()}|${parts.joinToString(",")}"
    }

    /** The smallest gap worth a line, in °C, after rounding. */
    const val THRESHOLD = 3

    /** Rounds away from zero at .5 either way, so -2.5 and 2.5 both read as 3. */
    private fun whole(c: Double) = (if (c < 0) -1 else 1) * abs(c).roundToInt()

    /** Mean of today minus yesterday over [hours], or null when either day lacks most of them. */
    private fun mean(today: DoubleArray, yesterday: DoubleArray, hours: IntRange): Double? {
        val d = hours.mapNotNull { h ->
            val a = today.getOrNull(h); val b = yesterday.getOrNull(h)
            if (a == null || b == null || a.isNaN() || b.isNaN()) null else a - b
        }
        return if (d.size * 2 < hours.count()) null else d.average()
    }

    /**
     * The gap worth saying, or null. Only parts of today not yet over count (the current one
     * included). The strongest part leads; neighbours that run the same way by 3° or more join it,
     * and the figure becomes their mean, so the words never claim more than the hours show.
     */
    fun gap(today: DoubleArray, yesterday: DoubleArray, nowHour: Int): Gap? {
        if (today.isEmpty() || yesterday.isEmpty()) return null
        val left = Part.values().filter { it.to > nowHour }
        val per = left.mapNotNull { p -> mean(today, yesterday, p.from until p.to)?.let { p to it } }
        val strong = per.filter { abs(whole(it.second)) >= THRESHOLD }
        val lead = strong.maxByOrNull { abs(it.second) } ?: return null
        val sign = lead.second < 0
        val i = per.indexOf(lead)
        var a = i; var b = i
        fun joins(k: Int) = per.getOrNull(k)?.let { (_, g) -> abs(whole(g)) >= THRESHOLD && (g < 0) == sign } == true
        while (joins(a - 1) && per[a - 1].first.ordinal == per[a].first.ordinal - 1) a--
        while (joins(b + 1) && per[b + 1].first.ordinal == per[b].first.ordinal + 1) b++
        val run = per.subList(a, b + 1).map { it.first }
        val m = mean(today, yesterday, run.first().from until run.last().to) ?: lead.second
        // A run's mean can dip under the threshold the parts each cleared: then the lead stands alone
        return if (abs(whole(m)) >= THRESHOLD) Gap(m, run) else Gap(lead.second, listOf(lead.first))
    }

    /** The gap's size as the screen shows temperature: whole degrees, °C or °F. */
    fun size(g: Gap, fahrenheit: Boolean) = abs(if (fahrenheit) g.celsius * 9 / 5 else g.celsius).roundToInt()

    /** The line, longest first: the narrowest column draws the longest form that fits. */
    fun lines(g: Gap, fahrenheit: Boolean): List<String> {
        val n = size(g, fahrenheit)
        val way = if (g.colder) "colder" else "warmer"
        return listOf("$n° $way than yesterday ${g.span}", "$n° $way than yesterday", "$n° $way")
    }

    // ---- tests only (debug builds): a stand-in yesterday, today's hours less a fixed gap ----

    private const val DEBUG = "ieri_debug"

    /** `--es ieri -4` makes today 4° colder than yesterday all day; `--es ieri none` clears it. */
    fun inject(c: Context, spec: String) {
        if (!debuggable(c)) return
        Store.prefs(c).edit().apply { if (spec == "none") remove(DEBUG) else spec.toDoubleOrNull()?.let { putFloat(DEBUG, it.toFloat()) } }.apply()
    }

    /** The stand-in gap (today minus yesterday), or null for the real yesterday. */
    fun shift(c: Context): Double? =
        if (debuggable(c) && Store.prefs(c).contains(DEBUG)) Store.prefs(c).getFloat(DEBUG, 0f).toDouble() else null

    private fun debuggable(c: Context) = (c.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
}
