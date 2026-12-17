package com.fergusonconsultancy.cielo

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.cerniera.kit.Sky
import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Aria: the weather outside decides how the page arrives (Mechack, 17 Dec 2026: "Yes start
 * development", on the weather-led entrance). Nothing is painted over the page. Every motion is
 * one Cielo already makes, bent by a reading:
 *
 * - **Wind:** pieces leave from upwind and drift into place downwind, the page leaning a little
 *   more the further down a piece sits; gusts carry them a touch past before they settle.
 * - **Rain:** the day's line draws with weight, sagging and lifting into place, and each hour's
 *   bead drops onto the axis as the line passes over it. Snow falls slower and sways.
 * - **Cloud:** the sun seats behind a veil and its glow opens only as far as the cover allows.
 * - **Low visibility:** pieces resolve later, out of the haze.
 * - **Night:** the moon seats in the sun's place, in its real phase, on a slower spring.
 * - **Clear and still:** the entrance exactly as it always was, the reference the others differ from.
 *
 * Bellezza Necessaria: every one of these is a force the forecast measured, none is chosen for looks.
 */
object Aria {

    /**
     * The air at the moment the page arrives.
     * [dx], [dy]: the wind's direction of travel on the screen (east right, north up, so +dy is down), scaled 0 to 1
     * by its strength. [gust]: 0 to 1, how much harder the gusts blow than the wind. [rain]: 0 to 1,
     * the weight of what is falling (0.25 for a drizzle, 1 for a downpour). [snow]: what falls is snow.
     * [veil]: 0 to 1, cloud over the sun. [haze]: 0 to 1, how little can be seen. [night]: the sun is down.
     */
    class Air(
        val dx: Float, val dy: Float, val gust: Float,
        val rain: Float, val snow: Boolean,
        val veil: Float, val haze: Float,
        val night: Boolean,
    ) {
        val wind get() = max(abs(dx), abs(dy))
        /** Clear, still and dry: nothing to bend, so the entrance plays as it always has. */
        val still get() = wind < 0.01f && rain < 0.01f && veil < 0.3f && haze < 0.01f
        val stamp get() = "dx=%.2f dy=%.2f gust=%.2f rain=%.2f snow=%b veil=%.2f haze=%.2f night=%b".format(dx, dy, gust, rain, snow, veil, haze, night)

        companion object { val CLEAR = Air(0f, 0f, 0f, 0f, false, 0f, 0f, false) }
    }

    /** How long a kept forecast's "current" readings still describe the air outside. */
    const val FRESH_MS = 90 * 60_000L

    /** The air over [p] at [now], from [f]. */
    fun of(p: Place, f: Forecast, now: Long = System.currentTimeMillis()): Air {
        val fresh = now - f.fetched in 0..FRESH_MS
        // A kept forecast older than that: the hour on the clock stands in for "now"
        val h = if (fresh) f.now else f.hourAt(now).takeIf { it >= 0 } ?: f.now
        val code = if (fresh) f.code else f.hCode.getOrElse(h) { f.code }
        val sky = Weather.describe(code).second
        val mm = f.hPrecip.getOrElse(h) { 0.0 }
        val chance = f.hRain.getOrElse(h) { 0 }

        // Wind, only when measured now: drift toward where it blows (it is named for where it comes from)
        var dx = 0f; var dy = 0f; var gust = 0f
        val kmh = if (fresh) f.wind else null
        val from = if (fresh) f.windDir else null
        if (kmh != null && from != null) {
            val s = smooth(6.0, 50.0, kmh)
            val a = Math.toRadians(from.toDouble())
            dx = (-sin(a)).toFloat() * s
            dy = cos(a).toFloat() * s      // north is up the screen, so a wind from the north drifts down
            f.gusts?.let { g -> gust = (((g - kmh) / max(kmh, 8.0)).toFloat().coerceIn(0f, 1f)) * s }
        }

        // What is falling, and how much: a drizzle barely moves, a downpour lands
        val wet = Weather.wet(code) || (chance >= 50 && mm >= 0.1)
        val rain = if (!wet) 0f else (0.25f + 0.75f * smooth(0.1, 4.0, mm))
        val snow = wet && sky == Weather.Sky.SNOW

        // Cloud over the sun: measured cover when fresh, else what the hour's sky says
        val veil = if (fresh && f.cloud != null) f.cloud / 100f else when (sky) {
            Weather.Sky.CLEAR -> 0.1f; Weather.Sky.PARTLY -> 0.5f; Weather.Sky.FOG -> 1f
            Weather.Sky.CLOUD -> 0.95f; else -> 0.9f
        }
        // How little can be seen: under 5 km the page resolves later, fog most of all
        var haze = if (fresh && f.visibility != null) 1f - smooth(200.0, 5000.0, f.visibility) else 0f
        if (sky == Weather.Sky.FOG) haze = max(haze, 0.7f)

        val night = Sky.sun(p.lat, p.lon, Instant.ofEpochMilli(now)).altitude < Sky.HORIZON
        return Air(dx, dy, gust, rain, snow, veil.coerceIn(0f, 1f), haze.coerceIn(0f, 1f), night)
    }

    /**
     * Tests only, debug builds: `--es aria "wind=45,dir=250,gusts=70,rain=3,cloud=80,vis=900,night=1,snow=1"`
     * stands in for the air, so every kind of entrance can be photographed on the emulator.
     */
    fun parse(s: String): Air? = runCatching {
        val m = s.split(',').mapNotNull { kv -> kv.split('=').takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val kmh = m["wind"]?.toDouble() ?: 0.0
        val from = Math.toRadians(m["dir"]?.toDouble() ?: 270.0)
        val st = smooth(6.0, 50.0, kmh)
        val gust = m["gusts"]?.toDouble()?.let { g -> ((g - kmh) / max(kmh, 8.0)).toFloat().coerceIn(0f, 1f) * st } ?: 0f
        val mm = m["rain"]?.toDouble() ?: 0.0
        val rain = if (mm <= 0.0) 0f else 0.25f + 0.75f * smooth(0.1, 4.0, mm)
        val vis = m["vis"]?.toDouble()
        Air((-sin(from)).toFloat() * st, cos(from).toFloat() * st, gust, rain, m["snow"] == "1" && rain > 0f,
            ((m["cloud"]?.toFloat() ?: 0f) / 100f).coerceIn(0f, 1f),
            if (vis == null) 0f else 1f - smooth(200.0, 5000.0, vis), m["night"] == "1")
    }.getOrNull()

    private fun smooth(a: Double, b: Double, x: Double): Float {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return (t * t * (3 - 2 * t)).toFloat()
    }

    // ---- the click as the sun seats, felt as the weather ----

    /**
     * The seat's click, given the air: crisp on a clear day, a soft damped thud in rain, muffled
     * under heavy cloud, a gust's rise before the click in a strong wind, and a low tick for the
     * moon. Through the touch channel, so the phone's own touch-feedback strength applies.
     */
    fun seat(view: View, air: Air?) {
        val v = runCatching { view.context.getSystemService(VibratorManager::class.java)?.defaultVibrator }.getOrNull()
        fun fallback() { view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
        if (air == null || v == null || !v.hasVibrator()) { fallback(); return }
        val parts: List<Triple<Int, Float, Int>> = when {
            air.night -> listOf(Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.75f, 0))
            air.rain > 0.01f -> listOf(Triple(VibrationEffect.Composition.PRIMITIVE_THUD, 0.25f + 0.3f * air.rain, 0))
            air.wind > 0.45f -> listOf(Triple(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.2f + 0.25f * air.wind, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.7f, 24))
            air.veil > 0.6f || air.haze > 0.3f -> listOf(Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.38f, 0))
            else -> { fallback(); return }
        }
        if (!v.areAllPrimitivesSupported(*parts.map { it.first }.toIntArray())) { fallback(); return }
        runCatching {
            val c = VibrationEffect.startComposition()
            parts.forEach { (prim, scale, delay) -> c.addPrimitive(prim, scale, delay) }
            if (Build.VERSION.SDK_INT >= 33) v.vibrate(c.compose(), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else v.vibrate(c.compose())
        }.onFailure { fallback() }
    }

    /** The phone's "remove animations" setting: then the page arrives plainly, whatever the weather. */
    fun animationsOff(c: Context): Boolean =
        runCatching { android.provider.Settings.Global.getFloat(c.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
}
