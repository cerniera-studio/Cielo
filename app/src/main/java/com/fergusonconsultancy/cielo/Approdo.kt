package com.fergusonconsultancy.cielo

import android.content.Context
import android.location.Geocoder
import com.cerniera.kit.Landing
import com.cerniera.kit.Partenza
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Approdo ("landing", 10 Dec 2026): when the next diary event has a place, the weather there at the
 * event's time, as one line under the glance.
 *
 * Cielo reads no calendar. Partenza (hosted by Fold Widgets) already finds the next event with a
 * place and where that place is on the map; it shares that at content://com.cerniera.partenza/landing,
 * and Cielo asks Open-Meteo for the hours there. No key, no new permission.
 */
object Approdo {

    /** What the line says: the place in a word, when, and the sky there then. */
    class There(
        val title: String, val start: Long, val placeName: String, val lat: Double, val lon: Double,
        val temp: Double, val code: Int, val isDay: Boolean, val rain: Int, val fetched: Long,
    ) {
        /** Changes whenever the line would read differently (the layout is cached on it). */
        val stamp get() = "$start|$placeName|${temp.roundToInt()}|$code|$rain"
    }

    private const val CACHE = "approdo_there"
    private const val DEBUG = "approdo_debug"
    private const val FRESH = 30 * 60_000L

    /**
     * The next event with a place. Debug builds can stand one in (CI's launch test):
     * `--es landing "Title|Place|lat|lon|minutes from now"`, or `--es landing none` to clear it.
     */
    fun landing(c: Context): Landing? {
        if (debuggable(c)) Store.prefs(c).getString(DEBUG, null)?.let { return injected(it) }
        return Partenza.landing(c)
    }

    fun inject(c: Context, spec: String) {
        if (!debuggable(c)) return
        Store.prefs(c).edit().apply {
            if (spec == "none") remove(DEBUG) else putString(DEBUG, spec.substringBeforeLast('|') + "|" + (System.currentTimeMillis() + (spec.substringAfterLast('|').toLongOrNull() ?: 120L) * 60_000L))
        }.apply()
    }

    private fun injected(s: String): Landing? = runCatching {
        val p = s.split('|')
        Landing(p[0], p[4].toLong(), p[1], p[2].toDouble(), p[3].toDouble())
    }.getOrNull()?.takeIf { it.start > System.currentTimeMillis() }

    private fun debuggable(c: Context) = (c.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * The weather at [l]'s place at its time: kept for half an hour, then asked again. Network
     * work: never on the main thread. Null when the forecast can't be had.
     */
    fun there(c: Context, l: Landing): There? {
        val now = System.currentTimeMillis()
        cached(c)?.takeIf { it.start == l.start && it.lat == l.lat && it.lon == l.lon && now - it.fetched < FRESH }?.let { return it }
        val fetched = runCatching { fetch(c, l, now) }.getOrNull()
        if (fetched != null) { keep(c, fetched); return fetched }
        // Offline: the last answer for this same event still stands
        return cached(c)?.takeIf { it.start == l.start && it.lat == l.lat && it.lon == l.lon }
    }

    private fun fetch(c: Context, l: Landing, now: Long): There? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${l.lat}&longitude=${l.lon}" +
            "&hourly=temperature_2m,weather_code,precipitation_probability,is_day&timeformat=unixtime&timezone=GMT&forecast_days=3"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000; conn.readTimeout = 12_000
        conn.setRequestProperty("User-Agent", "Cielo/1.0 (Android)")
        val body = try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
        val h = JSONObject(body).getJSONObject("hourly")
        val times = h.getJSONArray("time").let { a -> LongArray(a.length()) { a.getLong(it) } }
        val i = nearestHour(times, l.start)
        if (i < 0) return null
        fun d(k: String) = h.optJSONArray(k)?.takeIf { !it.isNull(i) }?.optDouble(i) ?: Double.NaN
        fun n(k: String) = h.optJSONArray(k)?.takeIf { !it.isNull(i) }?.optInt(i) ?: 0
        return There(l.title, l.start, placeName(c, l), l.lat, l.lon, d("temperature_2m"), n("weather_code"), n("is_day") == 1,
            n("precipitation_probability"), now)
    }

    /**
     * The town, from the map (the phone's Geocoder), or else from the diary's own words. Never the
     * county: "Greater Manchester" crowded the turned cover down to the temperature alone (10 Dec).
     */
    private fun placeName(c: Context, l: Landing): String {
        val town = runCatching {
            if (!Geocoder.isPresent()) null
            else @Suppress("DEPRECATION") Geocoder(c, Locale.UK).getFromLocation(l.lat, l.lon, 1)?.firstOrNull()
                ?.locality
        }.getOrNull()
        return town?.takeIf { it.isNotBlank() } ?: shortPlace(l.where)
    }

    private fun keep(c: Context, t: There) = Store.prefs(c).edit().putString(CACHE, JSONObject()
        .put("title", t.title).put("start", t.start).put("place", t.placeName).put("lat", t.lat).put("lon", t.lon)
        .put("temp", t.temp).put("code", t.code).put("day", t.isDay).put("rain", t.rain).put("fetched", t.fetched).toString()).apply()

    private fun cached(c: Context): There? = runCatching {
        val o = JSONObject(Store.prefs(c).getString(CACHE, null)!!)
        There(o.getString("title"), o.getLong("start"), o.getString("place"), o.getDouble("lat"), o.getDouble("lon"),
            o.getDouble("temp"), o.getInt("code"), o.getBoolean("day"), o.getInt("rain"), o.getLong("fetched"))
    }.getOrNull()

    // ---- pure, tested on the JVM ----

    /** The hour (index into [times], unix seconds) nearest [startMs], or -1 if the forecast doesn't reach it. */
    fun nearestHour(times: LongArray, startMs: Long): Int {
        if (times.isEmpty()) return -1
        val s = startMs / 1000
        if (s < times.first() - 1800 || s > times.last() + 1800) return -1
        return times.indices.minByOrNull { abs(times[it] - s) } ?: -1
    }

    private val postcode = Regex("\\b[A-Z]{1,2}[0-9][A-Z0-9]?\\s*[0-9][A-Z]{2}\\b", RegexOption.IGNORE_CASE)

    /**
     * A diary place in a word, when the map has no town name: the last part that reads as a place,
     * without its postcode. "Deloitte, 1 City Square, Leeds LS1 2AL" -> "Leeds".
     */
    fun shortPlace(where: String): String {
        val parts = where.split(',').map { postcode.replace(it, "").trim() }.filter { it.isNotEmpty() }
        val named = parts.lastOrNull { p -> !p.first().isDigit() && !p.equals("UK", true) && !p.equals("United Kingdom", true) && !p.equals("England", true) }
        return (named ?: where.trim()).take(28)
    }

    /** "today", "tomorrow" or the weekday, as the phone's own clock sees the event. */
    fun dayWord(start: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val a = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val b = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        return when (ChronoUnit.DAYS.between(a, b)) {
            0L -> ""
            1L -> "tomorrow"
            else -> b.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.UK)
        }
    }

    /**
     * Whether the event falls on [date] ("2026-12-20"), a day of the forecast. Looking at another day
     * of the week, an event that isn't on it says nothing about it, so its line leaves.
     */
    fun isOn(start: Long, date: String?, zone: ZoneId = ZoneId.systemDefault()): Boolean =
        date != null && Instant.ofEpochMilli(start).atZone(zone).toLocalDate().toString() == date.take(10)

    fun clock(start: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.UK).format(Instant.ofEpochMilli(start).atZone(zone))

    /**
     * The line, longest first, for the drawing to take the first that fits:
     * "Manchester at 14:00 · 9°, light rain, 70% chance", then without the chance, then without the words.
     */
    fun lines(place: String, day: String, clock: String, temp: String, words: String, rain: Int): List<String> {
        val head = if (day.isEmpty()) "$place at $clock" else "$place $day at $clock"
        val w = words.replaceFirstChar { it.lowercase(Locale.UK) }
        return listOfNotNull(
            if (rain >= 20) "$head · $temp, $w, $rain% chance" else null,
            "$head · $temp, $w",
            "$head · $temp",
        )
    }
}
