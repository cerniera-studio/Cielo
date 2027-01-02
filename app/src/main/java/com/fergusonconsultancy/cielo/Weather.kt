package com.fergusonconsultancy.cielo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

class Place(val id: String, val name: String, val detail: String, val lat: Double, val lon: Double, val here: Boolean = false) {
    fun json() = JSONObject().put("id", id).put("name", name).put("detail", detail).put("lat", lat).put("lon", lon).put("here", here)

    companion object {
        fun of(j: JSONObject) = Place(j.getString("id"), j.getString("name"), j.optString("detail"),
            j.getDouble("lat"), j.getDouble("lon"), j.optBoolean("here"))
        fun id(lat: Double, lon: Double) = "%.3f,%.3f".format(Locale.ROOT, lat, lon)
    }
}

/**
 * Everything Open-Meteo returned for one place, in the place's own time. Hourly arrays start at
 * 00:00 today and run for [days] days, so the day curve can show any day of the week. Anything
 * beyond temperature, sky and the daily range may be missing, and the app only shows what it has.
 */
class Forecast(
    val fetched: Long,
    val nowTime: String,
    val now: Int,
    val temp: Double, val feels: Double?, val humidity: Int?, val code: Int, val isDay: Boolean,
    val wind: Double?, val windDir: Int?, val gusts: Double?, val cloud: Int?, val visibility: Double?, val uv: Double?,
    val hTime: List<String>, val hTemp: DoubleArray, val hCode: IntArray, val hRain: IntArray, val hPrecip: DoubleArray, val hDay: BooleanArray,
    val dDate: List<String>, val dCode: IntArray, val dMax: DoubleArray, val dMin: DoubleArray, val dRain: IntArray,
    val dPrecip: DoubleArray, val dRise: List<String>, val dSet: List<String>, val dUv: DoubleArray,
    val aqi: Int?,
    /** The place's offset from UTC, so an hour in [hTime] can be turned into a real instant. */
    val offset: Int = 0,
    /**
     * Ieri: yesterday's hourly temperatures, 00:00 to 23:00 in the place's time, kept apart so every
     * index above still starts at today's midnight. Empty when the forecast was kept before Ieri.
     */
    val yTemp: DoubleArray = DoubleArray(0),
    /** Giorno: each day's strongest wind and gust (km/h), its prevailing direction, feels-like range and worst air. */
    val dWind: DoubleArray = DoubleArray(0), val dGust: DoubleArray = DoubleArray(0), val dDir: DoubleArray = DoubleArray(0),
    val dFeelsMax: DoubleArray = DoubleArray(0), val dFeelsMin: DoubleArray = DoubleArray(0), val dAqi: DoubleArray = DoubleArray(0),
) {
    val days get() = dDate.size

    /** Minutes since midnight for a "yyyy-MM-ddTHH:mm" time; -1 for a short or malformed one, never a crash. */
    fun minutes(t: String): Int {
        if (t.length < 16) return -1
        val h = t.substring(11, 13).toIntOrNull()?.takeIf { it in 0..23 } ?: return -1
        val m = t.substring(14, 16).toIntOrNull()?.takeIf { it in 0..59 } ?: return -1
        return h * 60 + m
    }

    fun hourOf(i: Int) = hTime.getOrNull(i)?.substring(11, 16) ?: ""

    /** The day's 24 hourly temperatures, or fewer at the end of the forecast. */
    fun dayTemps(d: Int): DoubleArray {
        val a = (d * 24).coerceAtMost(hTemp.size)
        val b = (a + 24).coerceAtMost(hTemp.size)
        return hTemp.copyOfRange(a, b)
    }

    /** The instant an hour in [hTime] begins, epoch milliseconds. */
    fun epoch(i: Int): Long = runCatching {
        java.time.LocalDateTime.parse(hTime[i]).toEpochSecond(java.time.ZoneOffset.ofTotalSeconds(offset)) * 1000
    }.getOrDefault(-1L)

    /** The hour holding [at] (epoch ms), or -1 when the forecast doesn't reach it. */
    fun hourAt(at: Long): Int {
        val first = epoch(0)
        if (first < 0 || at < first) return -1
        val i = ((at - first) / 3_600_000L).toInt()
        return if (i < hTime.size) i else -1
    }

    /** How far through daylight the place is now: 0 at sunrise, 1 at sunset; outside 0..1 at night. */
    fun daylight(): Float {
        val rise = minutes(dRise.getOrNull(0) ?: return 0.5f)
        val set = minutes(dSet.getOrNull(0) ?: return 0.5f)
        if (rise < 0 || set <= rise) return 0.5f
        val now = minutes(nowTime)
        if (rise < 0 || set <= rise || now < 0) return 0.5f
        return (now - rise).toFloat() / (set - rise)
    }
}

object Weather {

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000; conn.readTimeout = 12_000
        conn.setRequestProperty("User-Agent", "Cielo/1.0 (Android)")
        try {
            if (conn.responseCode !in 200..299) throw java.io.IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
    }

    /** Tests only, debug builds: ms each service is made to wait, the forecast's then the air's. */
    @Volatile var slow: List<Long> = emptyList()
    private fun lag(i: Int) { if (BuildConfig.DEBUG) slow.getOrNull(i)?.let { Thread.sleep(it) } }

    /**
     * Asks for both at once and answers with the [sky] as soon as it's in, giving the [air] at most
     * [grace] ms more. One after the other, a slow air quality service held a forecast already in hand
     * for up to 12 s, with the page drawing its loading bead all the while (Job 59). The sky's failure
     * is thrown, the air's is null.
     */
    fun together(sky: () -> String, air: () -> String, grace: Long = 3_000): Pair<String, String?> {
        val a = java.util.concurrent.FutureTask(air)
        Thread(a, "cielo-air").apply { isDaemon = true }.start()
        try {
            val s = sky()
            return s to try { a.get(grace, java.util.concurrent.TimeUnit.MILLISECONDS) }
                catch (e: java.util.concurrent.ExecutionException) { null }
                catch (e: java.util.concurrent.TimeoutException) { null }
        } finally { a.cancel(true) }
    }

    /** Fetches, checks it reads back cleanly, keeps it. Network work: never on the main thread. */
    fun refresh(c: Context, p: Place): Forecast {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&forecast_days=8&past_days=1" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m," +
            // pressure and dew point: Cielo doesn't draw them, but Fold Widgets' tiles do (Unisono)
            "wind_direction_10m,wind_gusts_10m,cloud_cover,visibility,uv_index,pressure_msl,dew_point_2m" +
            "&hourly=temperature_2m,weather_code,precipitation_probability,precipitation,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum," +
            "sunrise,sunset,uv_index_max," +
            // Giorno: the tiles for a coming day
            "wind_speed_10m_max,wind_gusts_10m_max,wind_direction_10m_dominant,apparent_temperature_max,apparent_temperature_min"
        // Air quality is a separate service, asked at the same moment; without it everything else still shows
        val (sky, air) = together({ lag(0); get(url) }, { lag(1); get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${p.lat}&longitude=${p.lon}&current=european_aqi,grass_pollen,birch_pollen,alder_pollen&hourly=european_aqi&forecast_days=7&timezone=auto") })
        val json = JSONObject(sky)
        val at = System.currentTimeMillis()
        val got = air != null && runCatching {
            val aq = JSONObject(air)
            json.put("aq", aq.getJSONObject("current").put("read", at))
            aq.optJSONObject("hourly")?.let { json.put("aqHours", it) }
        }.isSuccess
        // Late or missing: the last reading stands for an hour from when it was taken, so its tile doesn't come and go
        if (!got) runCatching {
            val kept = JSONObject(Store.prefs(c).getString("f_" + p.id, null)!!)
            val aq = kept.getJSONObject("aq")
            if (at - aq.optLong("read", kept.optLong("fetched")) in 0..3_600_000L) {
                json.put("aq", aq.put("read", aq.optLong("read", kept.optLong("fetched"))))
                kept.optJSONObject("aqHours")?.let { json.put("aqHours", it) }
            }
        }
        json.put("fetched", at)
        val f = parse(json)
        Store.prefs(c).edit().putString("f_" + p.id, json.toString()).apply()
        // Senso (in the Kit) watches the rain Cielo shares; tell it the forecast moved
        runCatching { c.contentResolver.notifyChange(RainProvider.URI, null) }
        // Unisono: Fold Widgets' weather is this same forecast when this is the home place
        if (p.id == RainProvider.home(c)?.id) Unisono.tell(c)
        return f
    }

    fun cached(c: Context, p: Place): Forecast? =
        runCatching { parse(JSONObject(Store.prefs(c).getString("f_" + p.id, null)!!)) }.getOrNull()

    fun search(name: String): List<Place> {
        val json = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=8&language=en&format=json&name=" + URLEncoder.encode(name, "UTF-8")))
        val r = json.optJSONArray("results") ?: return emptyList()
        return (0 until r.length()).map { i ->
            val o = r.getJSONObject(i)
            val lat = o.getDouble("latitude"); val lon = o.getDouble("longitude")
            Place(Place.id(lat, lon), o.getString("name"),
                listOfNotNull(o.optString("admin1").takeIf { it.isNotEmpty() }, o.optString("country").takeIf { it.isNotEmpty() }).joinToString(", "),
                lat, lon)
        }
    }

    private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONArray?.d(n: Int) = DoubleArray(n) { i -> if (this == null || isNull(i)) Double.NaN else optDouble(i) }
    private fun JSONArray?.i(n: Int, default: Int = 0) = IntArray(n) { i -> if (this == null || isNull(i)) default else optInt(i) }
    private fun JSONArray?.s(n: Int) = List(n) { i -> if (this == null || isNull(i)) "" else optString(i) }

    fun parse(j: JSONObject): Forecast {
        val cur = j.getJSONObject("current")
        val h = j.getJSONObject("hourly")
        val d = j.getJSONObject("daily")
        val nowTime = cur.getString("time")
        // Ieri: past_days=1 puts yesterday at the front of both series. Everything before today's
        // date (the place's own) is set aside, so the forecast still starts at today's midnight
        val today = nowTime.take(10)
        val hAll = h.getJSONArray("time").length()
        val dAll = d.getJSONArray("time").length()
        val hAllTime = h.getJSONArray("time").s(hAll)
        val hk = hAllTime.indexOfFirst { it.take(10) >= today }.let { if (it < 0) 0 else it }
        val dk = d.getJSONArray("time").s(dAll).indexOfFirst { it >= today }.let { if (it < 0) 0 else it }
        fun JSONArray?.hd() = this.d(hAll).copyOfRange(hk, hAll)
        fun JSONArray?.hi(default: Int = 0) = this.i(hAll, default).copyOfRange(hk, hAll)
        fun JSONArray?.dd() = this.d(dAll).copyOfRange(dk, dAll)
        fun JSONArray?.di() = this.i(dAll).copyOfRange(dk, dAll)
        fun JSONArray?.ds() = this.s(dAll).drop(dk)
        val allTemp = h.getJSONArray("temperature_2m").d(hAll)
        val hTime = hAllTime.drop(hk)
        val now = hTime.indexOfFirst { it.take(13) == nowTime.take(13) }.coerceAtLeast(0)
        val aq = j.optJSONObject("aq")
        fun daily(k: String) = d.optJSONArray(k)?.dd() ?: DoubleArray(0)
        val dates = d.getJSONArray("time").ds()
        val aqh = j.optJSONObject("aqHours")
        val aqTimes = aqh?.optJSONArray("time")?.let { it.s(it.length()) } ?: emptyList()
        return Forecast(
            fetched = j.optLong("fetched", 0L), nowTime = nowTime, now = now,
            temp = cur.getDouble("temperature_2m"), feels = cur.num("apparent_temperature"),
            humidity = cur.num("relative_humidity_2m")?.roundToInt(), code = cur.optInt("weather_code"),
            isDay = cur.optInt("is_day", 1) == 1, wind = cur.num("wind_speed_10m"), windDir = cur.num("wind_direction_10m")?.roundToInt(),
            gusts = cur.num("wind_gusts_10m"), cloud = cur.num("cloud_cover")?.roundToInt(), visibility = cur.num("visibility"),
            uv = cur.num("uv_index"),
            hTime = hTime, hTemp = allTemp.copyOfRange(hk, hAll), hCode = h.optJSONArray("weather_code").hi(),
            hRain = h.optJSONArray("precipitation_probability").hi(), hPrecip = h.optJSONArray("precipitation").hd(),
            hDay = h.optJSONArray("is_day").hi(1).map { it == 1 }.toBooleanArray(),
            dDate = dates, dCode = d.optJSONArray("weather_code").di(),
            dMax = d.getJSONArray("temperature_2m_max").dd(), dMin = d.getJSONArray("temperature_2m_min").dd(),
            dRain = d.optJSONArray("precipitation_probability_max").di(), dPrecip = d.optJSONArray("precipitation_sum").dd(),
            dRise = d.optJSONArray("sunrise").ds(), dSet = d.optJSONArray("sunset").ds(), dUv = d.optJSONArray("uv_index_max").dd(),
            aqi = aq?.num("european_aqi")?.roundToInt(),
            offset = j.optInt("utc_offset_seconds", 0),
            yTemp = allTemp.copyOfRange(maxOf(0, hk - 24), hk),
            dWind = daily("wind_speed_10m_max"), dGust = daily("wind_gusts_10m_max"), dDir = daily("wind_direction_10m_dominant"),
            dFeelsMax = daily("apparent_temperature_max"), dFeelsMin = daily("apparent_temperature_min"),
            dAqi = if (aqTimes.isEmpty()) DoubleArray(0) else Giorno.airByDay(dates, aqTimes, aqh?.optJSONArray("european_aqi").d(aqTimes.size)),
        )
    }

    enum class Sky { CLEAR, PARTLY, CLOUD, FOG, DRIZZLE, RAIN, SNOW, STORM }

    fun describe(code: Int, day: Boolean = true): Pair<String, Sky> = when (code) {
        0 -> (if (day) "Clear" else "Clear night") to Sky.CLEAR
        1 -> (if (day) "Mainly clear" else "Mainly clear night") to Sky.CLEAR
        2 -> "Partly cloudy" to Sky.PARTLY
        3 -> "Overcast" to Sky.CLOUD
        45 -> "Fog" to Sky.FOG
        48 -> "Freezing fog" to Sky.FOG
        51, 53 -> "Drizzle" to Sky.DRIZZLE
        55 -> "Heavy drizzle" to Sky.DRIZZLE
        56, 57 -> "Freezing drizzle" to Sky.DRIZZLE
        61 -> "Light rain" to Sky.RAIN
        63 -> "Rain" to Sky.RAIN
        65 -> "Heavy rain" to Sky.RAIN
        66, 67 -> "Freezing rain" to Sky.RAIN
        71 -> "Light snow" to Sky.SNOW
        73 -> "Snow" to Sky.SNOW
        75 -> "Heavy snow" to Sky.SNOW
        77 -> "Snow grains" to Sky.SNOW
        80 -> "Light showers" to Sky.RAIN
        81 -> "Showers" to Sky.RAIN
        82 -> "Heavy showers" to Sky.RAIN
        85, 86 -> "Snow showers" to Sky.SNOW
        95 -> "Thunderstorm" to Sky.STORM
        96, 99 -> "Thunder and hail" to Sky.STORM
        else -> "Unsettled" to Sky.CLOUD
    }

    fun wet(code: Int) = describe(code).second.let { it == Sky.RAIN || it == Sky.DRIZZLE || it == Sky.STORM || it == Sky.SNOW }

    fun dayName(date: String, index: Int, short: Boolean = true): String = when (index) {
        0 -> "Today"
        1 -> if (short) "Tmrw" else "Tomorrow"
        else -> runCatching { LocalDate.parse(date).dayOfWeek.getDisplayName(if (short) TextStyle.SHORT else TextStyle.FULL, Locale.UK) }.getOrDefault("")
    }

    /**
     * The glance: the one thing worth knowing about the next twelve hours. This is what Brolly was
     * named for, so it is the first words on the screen. Coro (Kit), Accordo (Sveglia) and [Indomani]
     * speak by the same rules: change them together.
     */
    fun verdict(f: Forecast): String {
        val end = minOf(f.now + 13, f.hRain.size)
        if (end <= f.now) return describe(f.code, f.isDay).first
        val snow = (f.now until end).any { describe(f.hCode[it]).second == Sky.SNOW && f.hRain[it] >= 40 }
        val word = if (snow) "Snow" else "Rain"
        val wetNow = wet(f.code) && f.hRain[f.now] >= 40
        if (wetNow) {
            val dry = (f.now + 1 until end).firstOrNull { f.hRain[it] < 30 && !wet(f.hCode[it]) }
            return if (dry == null) "$word for the next twelve hours" else "$word easing by ${f.hourOf(dry)}"
        }
        val likely = likely(f)
        if (likely != null) return (if (f.hRain[likely] >= 70) "$word from " else "$word likely from ") + f.hourOf(likely)
        val chance = (f.now + 1 until end).firstOrNull { f.hRain[it] >= 30 }
        if (chance != null) return "A chance of showers around ${f.hourOf(chance)}"
        return if (snow) "Snow possible later" else "Dry for the next twelve hours"
    }

    /**
     * The hour the glance names in "Rain likely from 13:00" (an index into the hours), or null when it
     * names none: raining already, or nothing at 50% in the next twelve hours. The line under the
     * glance starts from here too, so the two never give different hours (23 Dec 2026).
     */
    fun likely(f: Forecast): Int? {
        val end = minOf(f.now + 13, f.hRain.size)
        if (end <= f.now || (wet(f.code) && f.hRain[f.now] >= 40)) return null
        return (f.now + 1 until end).firstOrNull { f.hRain[it] >= 50 }
    }

    /** The week in one line: which days are wet, which is warmest. */
    fun weekLine(f: Forecast): String {
        val n = minOf(7, f.days)
        if (n == 0) return ""
        val wetDays = (0 until n).filter { f.dRain[it] >= 50 }
        fun name(i: Int) = dayName(f.dDate[i], i, short = false).let { if (i == 0) "today" else if (i == 1) "tomorrow" else it }
        val one = when {
            wetDays.isEmpty() -> "Dry all week."
            wetDays.size == n -> "Wet all week."
            wetDays.size == 1 -> "Wet ${name(wetDays[0])}."
            wetDays.size == 2 -> "Wet ${name(wetDays[0])} and ${name(wetDays[1])}."
            else -> "Rain on ${wetDays.size} days."
        }
        val warm = (0 until n).maxByOrNull { f.dMax[it] } ?: 0
        return "$one Warmest ${name(warm)}."
    }

    fun compass(deg: Int) = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[Math.floorMod(Math.round(deg / 45f), 8)]
}

/** Places and settings, kept on the phone. */
object Store {
    fun prefs(c: Context) = c.getSharedPreferences("cielo", Context.MODE_PRIVATE)

    val LEEDS = Place(Place.id(53.7997, -1.5492), "Leeds", "England, United Kingdom", 53.7997, -1.5492)

    /**
     * Esordio: run before anything else reads the store (a provider's onCreate comes first in any
     * process). A phone that already had Cielo keeps Leeds, °C and mph, which used to be assumed and
     * never written; a new phone starts with no place, and its region's units.
     */
    fun settle(c: Context) {
        val p = prefs(c)
        // Left Settings on 25 Dec 2026: the rain test, with its log, and the unit for visibility, now a word
        if (p.contains("scroscio_log") || p.contains("sight")) p.edit().remove("scroscio_log").remove("sight").apply()
        val kept = p.all.keys
        if (Esordio.MARK in kept) return
        val owed = Esordio.owed(kept)
        p.edit().apply {
            if ("places" in owed) putString("places", JSONArray().put(LEEDS.json()).toString())
            if ("fahrenheit" in owed) putBoolean("fahrenheit", false)
            if ("wind" in owed) putString("wind", "mph")
            putBoolean(Esordio.MARK, true)
        }.apply()
    }

    /** The saved places; none on a phone new to Cielo, which is what brings up Esordio. */
    fun places(c: Context): MutableList<Place> {
        val raw = prefs(c).getString("places", null) ?: return mutableListOf()
        return runCatching {
            val a = JSONArray(raw); (0 until a.length()).map { Place.of(a.getJSONObject(it)) }.toMutableList()
        }.getOrNull() ?: mutableListOf()
    }

    fun savePlaces(c: Context, list: List<Place>) {
        val before = places(c).let { ps -> ps.firstOrNull { it.here } ?: ps.firstOrNull() }
        prefs(c).edit().putString("places", JSONArray().apply { list.forEach { put(it.json()) } }.toString()).apply()
        // Unisono: the home place moved (a new first place, or "Your location" found somewhere else)
        val after = list.firstOrNull { it.here } ?: list.firstOrNull()
        if (after != null && (before == null || after.id != before.id || after.lat != before.lat || after.lon != before.lon || after.name != before.name)) Unisono.tell(c)
    }

    /** Until chosen in Settings, whatever the phone's region uses (Esordio). */
    var Context.fahrenheit: Boolean
        get() = prefs(this).run { if (contains("fahrenheit")) getBoolean("fahrenheit", false) else Esordio.fahrenheit(Esordio.phone()) }
        set(v) = prefs(this).edit().putBoolean("fahrenheit", v).apply()

    /** "mph", "kmh" or "ms". Until chosen in Settings, whatever the phone's region uses (Esordio). */
    var Context.windUnit: String
        get() = prefs(this).getString("wind", null) ?: Esordio.wind(Esordio.phone())
        set(v) = prefs(this).edit().putString("wind", v).apply()

    var Context.concentrato: Boolean
        get() = prefs(this).getBoolean("concentrato", true)
        set(v) = prefs(this).edit().putBoolean("concentrato", v).apply()

    /** Aria: the weather shapes how the page arrives. On unless turned off. */
    var Context.aria: Boolean
        get() = prefs(this).getBoolean("aria", true)
        set(v) = prefs(this).edit().putBoolean("aria", v).apply()

    var Context.haptics: Boolean
        get() = prefs(this).getBoolean("haptics", true)
        set(v) = prefs(this).edit().putBoolean("haptics", v).apply()

    /** A note, like a drop on glass, when a pull will refresh, and a lower one when it lands. */
    var Context.pullSound: Boolean
        get() = prefs(this).getBoolean("pull_sound", true)
        set(v) = prefs(this).edit().putBoolean("pull_sound", v).apply()

    /** Fluido: the screen leads with what matters today (rain or light). Rule of trust 5: it can be turned off. */
    var Context.arrange: Boolean
        get() = prefs(this).getBoolean("arrange", true)
        set(v) = prefs(this).edit().putBoolean("arrange", v).apply()

    /** Share the next rain with the family's apps (Senso, in the Kit). Times and chances only, never the place. */
    var Context.shareRain: Boolean
        get() = prefs(this).getBoolean("share_rain", true)
        set(v) = prefs(this).edit().putBoolean("share_rain", v).apply()

    /** Approdo: the weather at the next diary event's place, at its time, under the glance. */
    var Context.approdo: Boolean
        get() = prefs(this).getBoolean("approdo", true)
        set(v) = prefs(this).edit().putBoolean("approdo", v).apply()

    /** Ieri: yesterday traced under today's curve, and a line under the glance when today runs 3° apart. */
    var Context.ieri: Boolean
        get() = prefs(this).getBoolean("ieri", true)
        set(v) = prefs(this).edit().putBoolean("ieri", v).apply()

    /** Indomani: from sunset, tomorrow's daytime weather in one line under the glance. */
    var Context.indomani: Boolean
        get() = prefs(this).getBoolean("indomani", true)
        set(v) = prefs(this).edit().putBoolean("indomani", v).apply()

    var Context.page: Int
        get() = prefs(this).getInt("page", 0)
        set(v) = prefs(this).edit().putInt("page", v).apply()
}

/** Formatting that follows the settings. */
data class Units(val fahrenheit: Boolean, val wind: String) {
    fun t(c: Double): String = if (c.isNaN()) "–" else "${(if (fahrenheit) c * 9 / 5 + 32 else c).roundToInt()}°"
    fun w(kmh: Double): String = when (wind) {
        "kmh" -> "${kmh.roundToInt()} km/h"
        "ms" -> "${(kmh / 3.6).roundToInt()} m/s"
        else -> "${(kmh * 0.621371).roundToInt()} mph"
    }
}
