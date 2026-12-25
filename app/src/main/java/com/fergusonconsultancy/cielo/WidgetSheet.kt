package com.fergusonconsultancy.cielo

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.widget.ImageView
import android.widget.LinearLayout
import com.cerniera.kit.Family
import com.cerniera.kit.Finish
import com.cerniera.kit.Ground
import com.cerniera.kit.WeatherItem

/**
 * Cielo's widget, set up in one short sheet: the widget as it will look, then what it shows, then its look.
 * With Fold Widgets on the phone the look is chosen there, once for every Cerniera widget, so this only says so.
 */
@SuppressLint("ViewConstructor")
class WidgetSheet(context: Context, private val choosePlace: () -> Unit) : Sheet(context, "Cielo's widget") {
    private val picture = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true
        // Its room is kept from the start, so nothing below moves when the picture lands
        val d = context.resources.displayMetrics.density
        setImageDrawable(android.graphics.drawable.GradientDrawable().apply { setColor(Palette.RAISED); setSize(Math.round(W * d), Math.round(H * d)) })
        contentDescription = "Preview"
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: android.view.View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, 22f * d)
        }
    }
    private val hosted = Family.hostInstalled(context)
    /** Counts the previews asked for, so one overtaken by a newer choice is dropped. Stands above init, which asks for the first. */
    @Volatile private var asked = 0

    init {
        with(Bits) {
            val c = context
            body.addView(picture, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(14f).toInt() })
            val m = c.getSystemService(AppWidgetManager::class.java)
            val home = RainProvider.home(c)
            if (home == null) body.addView(c.placeRow("Choose a place", "The widget shows the first of your places, or where you are.", "Places", onAction = { choosePlace() }))
            if (m?.isRequestPinAppWidgetSupported == true) body.addView(c.placeRow("Add to home screen", "Your launcher asks where to put it. Drag its edges to any size.", "Add",
                onAction = { runCatching { m.requestPinAppWidget(ComponentName(c, SkyWidget::class.java), null, null) } }))
            body.addView(c.label("What it shows, as room allows"))
            for ((title, detail, items) in PARTS) body.addView(c.toggle(title, detail, items.all { SkyWidget.shows(c, it) }) { SkyWidget.setShows(c, items, it); draw() })
            body.addView(c.label("Look"))
            if (hosted) {
                val look = SkyWidget.look(c)
                val corner = Family.CORNERS.firstOrNull { it.second == look.radius }?.first ?: "${look.radius} dp"
                body.addView(c.placeRow("Fold Widgets' look", "${look.finish.short}, $corner corners, as every Cerniera widget wears.", "Open", onAction = {
                    runCatching { c.packageManager.getLaunchIntentForPackage(Family.HOST)?.let { c.startActivity(it) } }
                }))
            } else {
                val all = Finish.alphabetical()
                body.addView(com.cerniera.kit.Chips(c, all.map { it.short }, all.indexOf(SkyWidget.finish(c))) { SkyWidget.setFinish(c, all[it]); draw() })
                body.addView(c.segments(Family.CORNERS.map { it.first }, Family.CORNERS.indexOfFirst { it.second == SkyWidget.radius(c) }.coerceAtLeast(0)) { SkyWidget.setRadius(c, Family.CORNERS[it].second); draw() },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(14f).toInt() })
            }
            draw()
        }
    }

    /**
     * The widget over a sample wallpaper, drawn by the very code that draws the real one: off the main
     * thread, since frosting the glass takes long enough to hold up the sheet.
     */
    fun draw() {
        val n = ++asked
        painter.execute {
            if (n != asked) return@execute
            val made = runCatching { preview() }.getOrNull() ?: return@execute
            post { if (n == asked && !closing) { picture.setImageBitmap(made.first); picture.contentDescription = "Preview. ${made.second}" } }
        }
    }

    private fun preview(): Pair<Bitmap, String> {
        val c = context.applicationContext
        val d = c.resources.displayMetrics.density
        val w = W; val h = H; val m = 16f
        val wall = wallpaper(Math.round(w * d), Math.round(h * d))
        val x = Math.round(m * d); val pw = wall.width - 2 * x; val ph = wall.height - 2 * x
        val home = RainProvider.home(c); val now = System.currentTimeMillis()
        val fc = home?.let { p -> Store.prefs(c).getString("f_" + p.id, null)?.let { WidgetSky.card(it, with(Store) { c.fahrenheit }, now) } }
        val look = SkyWidget.look(c)
        val (pic, words) = SkyWidget.picture(c, pw, ph, d, look.finish, look.radius.toFloat(), Ground.of(Bitmap.createBitmap(wall, x, x, pw, ph), 0, true), home?.name, fc, now)
        Canvas(wall).drawBitmap(pic, x.toFloat(), x.toFloat(), null)
        return wall to words
    }

    companion object {
        /** The preview's size, dp. */
        private const val W = 320f
        private const val H = 292f
        private val painter = java.util.concurrent.Executors.newSingleThreadExecutor()

        private val PARTS = listOf(
            Triple("The next hours", "Time, sky and temperature, with the chance of rain.", setOf(WeatherItem.HOURLY)),
            Triple("The week ahead", "Each day's sky, low and high.", setOf(WeatherItem.WEEK)),
            Triple("High, low and feels like", "Beside the temperature now.", setOf(WeatherItem.RANGE, WeatherItem.FEELS)),
            Triple("Details", "Wind, sun, humidity, air and more, at the larger sizes.",
                setOf(WeatherItem.WIND, WeatherItem.HUMIDITY, WeatherItem.SUN, WeatherItem.UV, WeatherItem.AIR, WeatherItem.POLLEN, WeatherItem.PRESSURE, WeatherItem.VISIBILITY, WeatherItem.DEW)),
        )

        /** Cielo's dusk: smoked green falling to dark, with a low warm sun, so glass has something to show. */
        fun wallpaper(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            val cv = Canvas(b)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, w * 0.3f, h.toFloat(), intArrayOf(0xFF3E5A4E.toInt(), 0xFF22332C.toInt(), 0xFF0B110E.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            })
            val x = w * 0.78f; val y = h * 0.72f; val r = minOf(w, h) * 0.17f
            cv.drawCircle(x, y, r * 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(x, y, r * 3f, 0x70E0A860, 0x00E0A860, Shader.TileMode.CLAMP) })
            cv.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE7C07E.toInt() })
        }
    }
}
