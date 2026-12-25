package com.fergusonconsultancy.cielo

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import com.cerniera.kit.Backdrop
import com.cerniera.kit.Cornice
import com.cerniera.kit.CorniceRules
import com.cerniera.kit.Family
import com.cerniera.kit.Finish
import com.cerniera.kit.Ground
import com.cerniera.kit.Spec
import com.cerniera.kit.Surface
import com.cerniera.kit.WeatherCard
import com.cerniera.kit.WeatherItem
import com.cerniera.kit.WeatherWords
import com.cerniera.kit.WidgetBudget
import com.cerniera.kit.WidgetSizes
import org.json.JSONObject
import java.util.concurrent.Executors
import com.cerniera.kit.Forecast as CardForecast

/**
 * Cielo's own widget (25 Dec 2026). Mechack: "Please also build the Cielo widget from the same framework."
 *
 * The weather card is the Kit's, the one Fold Widgets draws, so the two are the same at every size and in every
 * orientation. What is Cielo's own: the home place and the forecast Cielo keeps for it (nothing is fetched for
 * the widget alone), Cielo's units and its words for the sky, and a tap that opens Cielo on that place.
 *
 * It wears Fold Widgets' look when that is installed, as every Cerniera widget does; without it, a finish and
 * corners of its own, chosen in Cielo's settings.
 */
class SkyWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = away { redraw(c); RainJob.keep(c) }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = away { redraw(c) }

    override fun onEnabled(c: Context) { RainJob.schedule(c) }
    /** The last one gone: the hourly job goes too, unless the rain is still shared. */
    override fun onDisabled(c: Context) { if (!with(Store) { c.shareRain }) RainJob.cancel(c) }

    override fun onDeleted(c: Context, ids: IntArray) {
        ids.forEach { Backdrop.forget(store(c), it) }
    }

    /** The pictures are drawn off the main thread: Android gives a receiver ten seconds, and the app opening waits for none of them. */
    private fun away(work: () -> Unit) {
        val hold: PendingResult? = goAsync()
        io.execute { try { work() } finally { runCatching { hold?.finish() } } }
    }

    companion object {
        const val EXTRA_ID = "widget_id"
        private val io = Executors.newSingleThreadExecutor()

        /** Where the widgets sit, and their look. Apart from Cielo's places and settings. */
        fun store(c: Context) = c.getSharedPreferences("cielo_widget", Context.MODE_PRIVATE)

        private fun ids(c: Context): IntArray =
            runCatching { AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, SkyWidget::class.java)) }.getOrDefault(IntArray(0))

        fun any(c: Context) = ids(c).isNotEmpty()

        /** Draws every Cielo widget again, on its own thread. Nothing happens where there is none. */
        fun refresh(c: Context, after: () -> Unit = {}) {
            val app = c.applicationContext
            io.execute { try { runCatching { redraw(app) } } finally { after() } }
        }

        // ---- the look and what it shows ----
        fun finish(c: Context): Finish = runCatching { Finish.valueOf(store(c).getString("finish", null)!!) }.getOrDefault(Finish.VETRO)
        fun setFinish(c: Context, f: Finish) { store(c).edit().putString("finish", f.name).apply(); refresh(c) }
        fun radius(c: Context) = store(c).getInt("radius", 24)
        fun setRadius(c: Context, dp: Int) { store(c).edit().putInt("radius", dp).apply(); refresh(c) }
        fun look(c: Context): Family.Look = Family.look(c, store(c), finish(c), radius(c))
        fun shows(c: Context, i: WeatherItem) = store(c).getBoolean("show_${i.name}", true)
        fun setShows(c: Context, items: Set<WeatherItem>, on: Boolean) {
            store(c).edit().apply { items.forEach { putBoolean("show_${it.name}", on) } }.apply(); refresh(c)
        }

        // ---- drawing ----
        /** One picture for each way round, portrait first, as the launcher lists them. */
        private fun redraw(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = ids(c)
            if (ids.isEmpty()) return
            val home = RainProvider.home(c)
            val now = System.currentTimeMillis()
            val fc = home?.let { p -> Store.prefs(c).getString("f_" + p.id, null)?.let { WidgetSky.card(it, with(Store) { c.fahrenheit }, now) } }
            val d = Backdrop.density(c)
            val screen = Backdrop.screenSize(c)
            Family.redraw(c, store(c), ids, { Family.sizes(m, it) }, finish(c), radius(c)) { id, look, ground ->
                // Within Android's cap on a widget's pictures, and drawn smaller if it is refused
                WidgetBudget.send(c, m, id) {
                    val budget = WidgetBudget.bytes(c)
                    val shrink = Math.sqrt(WidgetBudget.scale(c).toDouble()).toFloat()
                    val list = Family.sizes(m, id)
                    val now1 = if (screen.y >= screen.x) list.minBy { it.width / it.height } else list.maxBy { it.width / it.height }
                    val seat = Backdrop.seatHere(c, store(c), id)
                    val map = LinkedHashMap<SizeF, RemoteViews>()
                    var spent = 0L
                    // The size in use first, so it is never the one that gives way
                    WidgetSizes.withShared(listOf(now1) + list.filter { it != now1 }).forEachIndexed { at, (s, up) ->
                        val isNow = up == 1f && s == now1
                        var px = Math.round(s.width * d * up); var py = Math.round(s.height * d * up)
                        // Measured by a tap at this very size, on this screen: its true pixels, so nothing is resampled
                        if (isNow && seat != null && seat.exact && Math.abs(seat.repW - s.width) < 1.5f && Math.abs(seat.repH - s.height) < 1.5f) {
                            px = Math.round(seat.width); py = Math.round(seat.height)
                        }
                        val want = px.toLong() * py * 4
                        val k = shrink * (if (!isNow && spent + want > budget) Math.sqrt((budget - spent).coerceAtLeast(budget / 4).toDouble() / want).toFloat() else 1f)
                        val bw = Math.round(px * k).coerceAtLeast(60); val bh = Math.round(py * k).coerceAtLeast(40)
                        spent += bw.toLong() * bh * 4
                        val (pic, words) = picture(c, bw, bh, d * up * k, look.finish, look.radius.toFloat(), ground, home?.name, fc, now)
                        map[s] = RemoteViews(c.packageName, R.layout.sky_widget).apply {
                            setImageViewBitmap(R.id.picture, pic)
                            Cornice.hang(c, this, id, s, "Cielo", Cornice.part("picture", pic, d * up * k, CorniceRules.Fit.STRETCH))
                            setContentDescription(R.id.picture, words)
                            // Each widget's own tap for each of its sizes: Android keeps one intent to a code, so
                            // under a shared one every size would report the last (Play audit, 25 Dec 2026)
                            setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, id * 32 + at, open(c, id, s), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                        }
                    }
                    if (map.size == 1) map.values.first() else RemoteViews(map)
                }
            }
        }

        private fun open(c: Context, id: Int, s: SizeF) = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ID, id).putExtra("rw", s.width).putExtra("rh", s.height)

        /** A tap opened Cielo from the widget [i] names: keeps where that widget sits, and draws it again if that is new. True if it was one. */
        fun tapped(c: Context, i: Intent?): Boolean {
            val id = i?.getIntExtra(EXTRA_ID, -1)?.takeIf { it >= 0 } ?: return false
            val told = SizeF(i.getFloatExtra("rw", 0f), i.getFloatExtra("rh", 0f))
            if (Backdrop.record(c, store(c), i, id, null, null, true, told)) refresh(c)
            return true
        }

        /** The card at [bw] by [bh] px and density [d], and what is read aloud of it. */
        fun picture(c: Context, bw: Int, bh: Int, d: Float, finish: Finish, radius: Float, ground: Ground, place: String?, fc: CardForecast?, now: Long,
                    units: Units = with(Store) { Units(c.fahrenheit, c.windUnit) }, on: (WeatherItem) -> Boolean = { shows(c, it) }): Pair<Bitmap, String> {
            val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val cv = Cornice.canvas(b).apply { scale(d, d) }
            val w = bw / d; val h = bh / d
            val s = Surface(finish, ground, w, h, minOf(radius, minOf(w, h) / 2), 1.1f / d)
            s.paint(cv)
            // The finish fills the widget; what it says keeps clear of a launcher stack's dots
            val inner = Spec.above(s); val spec = Spec.of(inner)
            if (place == null || fc == null) {
                val title = if (place == null) "Choose a place" else "Fetching $place"
                val note = if (place == null) "Tap to tell Cielo where to look" else "The forecast arrives in a moment"
                WeatherCard.empty(c, cv, inner, spec, title, note)
                return b to "Weather: $title. Open Cielo"
            }
            val said = WeatherCard.paint(c, cv, inner, spec, place, fc, on, weekFirst = true, now = now, words = WidgetSky.words(units, fc, now))
            return b to "$place, ${WeatherCard.deg(fc.temp)}, ${Weather.describe(fc.code, fc.day).first}. $said" + "Open Cielo"
        }
    }
}

/** What the card needs from the forecast Cielo keeps. No Android in it, so it is tested on the JVM. */
object WidgetSky {
    private const val HOUR = 3_600_000L

    /**
     * The kept forecast [raw] as the card reads it, at [now]: its hour brought up to the present and its
     * temperatures in the unit chosen. Null when it can't be read, or no longer reaches today.
     *
     * A widget outlives the fetch that filled it: a phone with no signal overnight would go on showing
     * yesterday evening as now. So once the kept hour has passed, now is taken from the forecast's own
     * hours, and the readings only a fresh fetch can give (how it feels, the wind, the air) are left out.
     */
    fun card(raw: String, fahrenheit: Boolean, now: Long): CardForecast? = runCatching {
        val j = JSONObject(raw)
        if (!present(j, now)) return null
        if (fahrenheit) toFahrenheit(j)
        // On the 24-hour clock, as every time in Cielo is
        CardForecast.parse(j, hours24 = true)
    }.getOrNull()

    internal fun present(j: JSONObject, now: Long): Boolean {
        val cur = j.getJSONObject("current"); val h = j.getJSONObject("hourly"); val times = h.getJSONArray("time")
        val there = clock(now, j.optInt("utc_offset_seconds", 0))
        val hour = there.take(13)
        if (cur.getString("time").take(13) >= hour) return true
        val i = (0 until times.length()).firstOrNull { times.getString(it).take(13) == hour } ?: return false
        if (h.getJSONArray("temperature_2m").isNull(i)) return false
        val fresh = now - j.optLong("fetched", 0L) < 2 * HOUR
        cur.put("time", there)
        cur.put("temperature_2m", h.getJSONArray("temperature_2m").getDouble(i))
        cur.put("weather_code", h.getJSONArray("weather_code").optInt(i))
        cur.put("is_day", h.getJSONArray("is_day").optInt(i, 1))
        if (!fresh) {
            listOf("apparent_temperature", "relative_humidity_2m", "wind_speed_10m", "wind_direction_10m", "pressure_msl", "uv_index", "visibility", "dew_point_2m").forEach { cur.remove(it) }
            j.remove("aq")
        }
        return true
    }

    /** "yyyy-MM-ddTHH:mm" at [at], where the place's clock is [offset] seconds from UTC. */
    internal fun clock(at: Long, offset: Int): String = java.time.Instant.ofEpochMilli(at).atOffset(java.time.ZoneOffset.ofTotalSeconds(offset)).toLocalDateTime().toString().take(16)

    private fun toFahrenheit(j: JSONObject) {
        fun f(c: Double) = c * 9 / 5 + 32
        fun JSONObject.one(k: String) { if (has(k) && !isNull(k)) put(k, f(getDouble(k))) }
        fun JSONObject.all(k: String) { optJSONArray(k)?.let { a -> for (i in 0 until a.length()) if (!a.isNull(i)) a.put(i, f(a.getDouble(i))) } }
        j.getJSONObject("current").run { one("temperature_2m"); one("apparent_temperature"); one("dew_point_2m") }
        j.getJSONObject("hourly").all("temperature_2m")
        j.getJSONObject("daily").run { all("temperature_2m_max"); all("temperature_2m_min") }
    }

    /** Cielo's unit for the wind, and its own words for the sky, by night too. */
    fun words(u: Units, fc: CardForecast, now: Long) = WeatherWords(
        wind = { u.w(it) },
        sky = { code, day -> Weather.describe(code, day).first },
        clock = { clock(now, fc.sky?.offset ?: (java.util.TimeZone.getDefault().getOffset(now) / 1000)).substring(11, 16) },
    )
}

/** Fold Widgets' look or the wallpaper changed: the widget follows. */
class SkyLook : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Family.CHANGED) return
        // Held until the pictures are drawn, or Android may freeze Cielo half way through them
        val hold: PendingResult? = goAsync()
        SkyWidget.refresh(c) { runCatching { hold?.finish() } }
    }
}
