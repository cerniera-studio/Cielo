package com.fergusonconsultancy.cielo

import java.util.Locale
import kotlin.math.roundToInt

/** What a tile under the week can say. */
enum class Tile { WIND, SUN, FEELS, RAIN, UV, AIR, VIS }

/**
 * Giorno ("day", 19 Dec 2026): the tiles belong to the day on screen. On today they are readings,
 * headed Now; on any other day they are that day's forecast, headed with its name. A tile shows
 * only where there is something to say: no visibility for a coming day, and no air quality beyond
 * the days its own forecast reaches. Pure, tested on the JVM.
 */
object Giorno {

    private fun DoubleArray.on(d: Int): Double? = getOrNull(d)?.takeIf { !it.isNaN() }

    /** The tiles for day [d], the one that answers today's [lead] first when it is today. */
    fun tiles(f: Forecast, d: Int, lead: Today.Lead): List<Tile> {
        val t = mutableListOf<Tile>()
        if (d == 0 || f.dWind.on(d) != null) t += Tile.WIND
        t += Tile.SUN
        if (d == 0 || f.dFeelsMax.on(d) != null) t += Tile.FEELS
        // Giulietta: a tile shows only when it answers something that day
        if ((f.dPrecip.on(d) ?: 0.0) >= 0.2 || (f.dRain.getOrNull(d) ?: 0) >= 30) t += Tile.RAIN
        if ((f.dUv.on(d) ?: 0.0) >= 3.0) t += Tile.UV
        if (air(f, d) > 40) t += Tile.AIR
        if (d > 0) return t
        if ((f.visibility ?: 99_999.0) < 5_000.0) t += Tile.VIS
        // Fluido: the tile that answers today's lead comes first
        when (lead) {
            Today.Lead.RAIN -> { t -= Tile.RAIN; t.add(0, Tile.RAIN) }
            Today.Lead.LIGHT -> { val uv = Tile.UV in t; t -= Tile.SUN; t -= Tile.UV; t.add(0, Tile.SUN); if (uv) t.add(1, Tile.UV) }
            Today.Lead.PLAIN -> {}
        }
        return t
    }

    /** Gusts from about 40 mph (km/h): enough to be felt walking, so the wind leads. */
    const val GUSTY = 64.0
    /** Feels-like this far from the air's own temperature: worth knowing before going out. */
    const val FEELS_APART = 3.0
    /** UV from "high" on the index. */
    const val UV_HIGH = 6.0
    /** Air from "poor" on the European index. */
    const val AIR_POOR = 60
    /** Visibility under this (m): fog. */
    const val FOG = 1_000.0

    /**
     * Rilievo ("what stands out", 21 Dec 2026): the day's tiles, most relevant first, for whichever
     * day is on screen. What stands out that day leads, in this order: rain falling or forecast,
     * gusts from about 40 mph, feels-like 3° or more from the air, UV high, air poor, fog (today),
     * then the sun on a bright dry day. If fewer than two stand out, wind then feels-like follow,
     * the everyday readings; the rest keep their usual order. The first two sit at the foot of the
     * glance where there is room (the turned cover); every other shape reads them first too.
     */
    fun ranked(f: Forecast, d: Int, lead: Today.Lead): List<Tile> {
        val all = tiles(f, d, Today.Lead.PLAIN)
        fun DoubleArray.on(): Double? = getOrNull(d)?.takeIf { !it.isNaN() }
        val gust = listOfNotNull(f.dGust.on(), if (d == 0) f.gusts else null).maxOrNull() ?: 0.0
        val feelsApart = if (d == 0) f.feels?.let { kotlin.math.abs(it - f.temp) >= FEELS_APART } ?: false
            else listOfNotNull(
                f.dFeelsMax.on()?.let { m -> f.dMax.on()?.let { kotlin.math.abs(m - it) } },
                f.dFeelsMin.on()?.let { m -> f.dMin.on()?.let { kotlin.math.abs(m - it) } },
            ).any { it >= FEELS_APART }
        val bright = if (d == 0) lead == Today.Lead.LIGHT
            else Tile.RAIN !in all && f.dCode.getOrNull(d)?.let { Weather.describe(it).second.let { s -> s == Weather.Sky.CLEAR || s == Weather.Sky.PARTLY } } == true
        val stand = buildList {
            if (Tile.RAIN in all) add(Tile.RAIN)
            if (gust >= GUSTY) add(Tile.WIND)
            if (feelsApart) add(Tile.FEELS)
            if ((f.dUv.on() ?: 0.0) >= UV_HIGH) add(Tile.UV)
            if (air(f, d) > AIR_POOR) add(Tile.AIR)
            if (d == 0 && (f.visibility ?: 99_999.0) < FOG) add(Tile.VIS)
            if (bright) add(Tile.SUN)
        }.filter { it in all }
        val out = stand.toMutableList()
        if (out.size < 2) listOf(Tile.WIND, Tile.FEELS).filter { it in all && it !in out }.forEach { if (out.size < 2) out += it }
        all.filter { it !in out }.forEach { out += it }
        return out
    }

    /** The air's index: the reading now, or a coming day's worst hour (0 when it isn't forecast). */
    fun air(f: Forecast, d: Int): Int = if (d == 0) f.aqi ?: 0 else f.dAqi.on(d)?.roundToInt() ?: 0

    /** The heading over the tiles: readings are Now, a forecast is its day. */
    fun heading(f: Forecast, d: Int): String =
        if (d == 0) "NOW" else Weather.dayName(f.dDate.getOrElse(d) { "" }, d, short = false).uppercase(Locale.UK)

    /** A coming day's wind, longest first; the needle already points the way. */
    fun wind(dir: Int?, gusts: String?): List<String> {
        val from = dir?.let { Weather.compass(it) }
        return when {
            from == null && gusts == null -> listOf("")
            from == null -> listOf("Gusts $gusts")
            gusts == null -> listOf("From the $from")
            else -> listOf("From the $from · gusts $gusts", "$from · gusts $gusts", "From the $from")
        }
    }

    /** A day's rain: how much, or how likely when there is next to none, and when it peaks. */
    fun rain(f: Forecast, d: Int): Pair<String, List<String>> {
        val mm = f.dPrecip.on(d) ?: 0.0
        if (d > 0 && mm < 0.1) return "${f.dRain.getOrElse(d) { 0 }}%" to listOf("A trace at most", "A trace")
        val hours = (d * 24 until minOf(d * 24 + 24, f.hRain.size))
        val wettest = hours.maxByOrNull { f.hRain[it] * 1000 + (f.hPrecip.on(it) ?: 0.0) * 10 }
        return (if (mm < 0.1) "Trace" else "%.1f mm".format(Locale.UK, mm)) to
            (wettest?.let { listOf("Wettest around ${f.hourOf(it)}", "Wettest ${f.hourOf(it)}", "Peak ${f.hourOf(it)}") } ?: listOf(""))
    }

    /** Each day's worst hour of the European index; NaN where fewer than half its hours are forecast. */
    fun airByDay(dates: List<String>, times: List<String>, aqi: DoubleArray): DoubleArray = DoubleArray(dates.size) { d ->
        val h = times.indices.filter { times[it].take(10) == dates[d] && it < aqi.size && !aqi[it].isNaN() }.map { aqi[it] }
        if (h.size < 12) Double.NaN else h.max()
    }
}
