package com.fergusonconsultancy.cielo

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import com.cerniera.kit.Cornice
import com.cerniera.kit.Finish
import com.cerniera.kit.Ground
import com.cerniera.kit.Spec
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Debug builds only: Cielo's widget by its own code at every size the Fold can give one, over invented
 * weather, as pictures and a list of faults (words over words, past the glass, cut short, or under a stack's
 * dots). `--ez pin true` asks the launcher to place a real one instead.
 */
class WidgetMatrix : Activity() {
    private val dp = 2.625f

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (intent.getBooleanExtra("pin", false)) return
        Thread { try { render() } catch (e: Throwable) { File(filesDir, "widget-matrix.failed").writeText(e.stackTraceToString()) }; File(filesDir, "widget-matrix.done").writeText("done"); finish() }.start()
    }

    /** Android takes the request only from an app already at the front, which it isn't yet in onCreate. */
    private var pinned = false
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (!has || pinned || !intent.getBooleanExtra("pin", false)) return
        pinned = true
        getSystemService(AppWidgetManager::class.java).requestPinAppWidget(ComponentName(this, SkyWidget::class.java), null, null)
    }

    /** Invented weather for a place at 09:20 today: [wet] hours, [codes] by hour, [warm] added to every temperature. */
    private fun sky(wet: Map<Int, Int>, warm: Double, cloud: Int, at: Int, visibility: Double): Pair<String, Long> {
        val today = LocalDate.of(2026, 12, 25); val first = today.minusDays(1)
        val hours = (0 until 9 * 24)
        fun local(i: Int) = i - 24
        val temp = hours.map { h -> warm + 5 + 3 * Math.sin((h % 24 - 9) / 24.0 * 2 * Math.PI) }
        val rain = hours.map { wet[local(it)] ?: if (local(it) > 48 && local(it) % 24 in 12..15) 40 else 4 }
        val code = hours.map { if ((wet[local(it)] ?: 0) >= 50) 63 else if (local(it) % 24 in 9..13 || local(it) % 24 >= 20) cloud else 3 }
        val days = (0 until 9).map { first.plusDays(it.toLong()).toString() }
        val j = JSONObject().put("utc_offset_seconds", 0)
            .put("current", JSONObject().put("time", "%sT%02d:15".format(today, at)).put("temperature_2m", temp[24 + at]).put("apparent_temperature", temp[24 + at] - 3.4)
                .put("relative_humidity_2m", 84).put("weather_code", code[24 + at]).put("is_day", if (at in 8..15) 1 else 0).put("wind_speed_10m", 38.6).put("wind_direction_10m", 247)
                .put("visibility", visibility).put("uv_index", 0.8).put("pressure_msl", 1004.2).put("dew_point_2m", temp[24 + at] - 2))
            .put("hourly", JSONObject().put("time", JSONArray(hours.map { "%sT%02d:00".format(first.plusDays((it / 24).toLong()), it % 24) }))
                .put("temperature_2m", JSONArray(temp)).put("weather_code", JSONArray(code)).put("precipitation_probability", JSONArray(rain))
                .put("precipitation", JSONArray(rain.map { if (it >= 50) 1.2 else 0.0 })).put("is_day", JSONArray(hours.map { if (it % 24 in 8..15) 1 else 0 })))
            .put("daily", JSONObject().put("time", JSONArray(days)).put("weather_code", JSONArray(listOf(3, 63, 2, 71, 0, 80, 95, 45, 1)))
                .put("temperature_2m_max", JSONArray(days.indices.map { warm + 8 - it % 4 })).put("temperature_2m_min", JSONArray(days.indices.map { warm + 1 - it % 5 }))
                .put("precipitation_probability_max", JSONArray(listOf(20, 86, 5, 60, 0, 45, 90, 10, 0)))
                .put("sunrise", JSONArray(days.map { "${it}T08:21" })).put("sunset", JSONArray(days.map { "${it}T15:48" })))
            .put("aq", JSONObject().put("european_aqi", 45).put("grass_pollen", 0.0).put("birch_pollen", 0.2).put("alder_pollen", 0.0))
        val now = today.atTime(at, 20).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        return j.put("fetched", now - 5 * 60_000L).toString() to now
    }

    private class Case(val name: String, val place: String?, val sky: Pair<String, Long>?, val units: Units, val finish: Finish = Finish.VETRO)

    private fun render() {
        val out = File(filesDir, "widget-matrix").apply { deleteRecursively(); mkdirs() }
        val showers = mapOf(10 to 76, 11 to 76, 16 to 80, 17 to 80, 18 to 80, 19 to 80)
        val home = Units(false, "mph")
        val cases = listOf(
            Case("leeds", "Leeds", sky(showers, 2.0, 3, 9, 14_300.0), home),
            Case("dry", "Leeds", sky(emptyMap(), 2.0, 2, 9, 24_000.0), home, Finish.OTTONE),
            // The longest that can be asked of it: a long name, words for the night, frost, km/h
            Case("night", "Kirkby Lonsdale", sky(emptyMap(), -14.0, 1, 21, 900.0), Units(false, "kmh"), Finish.CARBONIO),
            Case("america", "San Francisco", sky(showers, 34.0, 0, 9, 24_140.0), Units(true, "ms"), Finish.AVORIO),
            Case("noplace", null, null, home), Case("waiting", "Leeds", null, home, Finish.CERAMICA))
        val faults = ArrayList<String>(); var drawn = 0
        val wall = Ground.flat(0xFF1B211E.toInt())
        for (k in cases) for ((w, h) in SIZES) {
            val fc = k.sky?.let { (raw, now) -> WidgetSky.card(raw, k.units.fahrenheit, now) ?: error("unread") }
            val (b, _) = SkyWidget.picture(this, Math.round(w * dp), Math.round(h * dp), dp, k.finish, 24f, wall, k.place, fc, k.sky?.second ?: 0L, k.units) { true }
            save(b, File(out, "${k.name}-${w}x$h.png")); drawn++
            val said = Cornice.words(b); val at = "${k.name} ${w}x$h"
            val dots = Spec.dots(w.toFloat(), h.toFloat()) > 0f
            for ((i, a) in said.withIndex()) {
                if (a.l < 2 * dp || a.t < 2 * dp || a.r > b.width - 2 * dp || a.b > b.height - 2 * dp) faults += "$at: OUTSIDE \"${a.text}\""
                if (a.text.endsWith("…")) faults += "$at: CUT \"${a.text}\""
                if (dots && a.b > b.height - 18f * dp) faults += "$at: DOTS \"${a.text}\""
                for (o in said.drop(i + 1)) if (minOf(a.r, o.r) - maxOf(a.l, o.l) > 1.5f * dp && minOf(a.b, o.b) - maxOf(a.t, o.t) > 1.5f * dp) faults += "$at: OVER \"${a.text}\" and \"${o.text}\""
            }
        }
        File(out, "faults.txt").writeText("$drawn drawn\n" + faults.joinToString("") { "$it\n" })
        samples(out, cases)
        val (raw, now) = cases[0].sky!!
        // The picker's picture, on the family's canvas
        val (b, _) = SkyWidget.picture(this, Math.round(255 * dp), Math.round(164 * dp), dp, Finish.CARBONIO, 24f, Ground.flat(0xFF16191A.toInt()), "Leeds", WidgetSky.card(raw, false, now), now, home) { true }
        val canvas = Bitmap.createBitmap(960, 960, Bitmap.Config.ARGB_8888)
        Canvas(canvas).drawBitmap(b, ((960 - b.width) / 2).toFloat(), ((960 - b.height) / 2).toFloat(), null)
        save(canvas, File(out, "preview_cielo.png"))
    }

    /** As they would sit on the Fold's home screens, glass reading the wallpaper behind it: the cover and the main screen, each way up. */
    private fun samples(out: File, cases: List<Case>) {
        class Spot(val k: Int, val x: Int, val y: Int, val w: Int, val h: Int, val f: Finish)
        fun scene(name: String, w: Int, h: Int, vararg spots: Spot) {
            val wall = WidgetSheet.wallpaper(Math.round(w * dp), Math.round(h * dp))
            val shot = wall.copy(Bitmap.Config.ARGB_8888, true); val cv = Canvas(shot)
            for (s in spots) {
                val k = cases[s.k]; val (raw, now) = k.sky!!
                val x = Math.round(s.x * dp); val y = Math.round(s.y * dp); val pw = Math.round(s.w * dp); val ph = Math.round(s.h * dp)
                val (b, _) = SkyWidget.picture(this, pw, ph, dp, s.f, 24f, Ground.of(Bitmap.createBitmap(wall, x, y, pw, ph), 0, true), k.place, WidgetSky.card(raw, k.units.fahrenheit, now), now, k.units) { true }
                cv.drawBitmap(b, x.toFloat(), y.toFloat(), null)
            }
            save(shot, File(out, "scene-$name.png"))
        }
        scene("cover-upright", 411, 960, Spot(0, 13, 60, 385, 226, Finish.VETRO), Spot(1, 13, 302, 186, 186, Finish.ROSSO), Spot(3, 212, 302, 186, 186, Finish.AVORIO), Spot(1, 13, 504, 385, 100, Finish.CARBONIO), Spot(0, 13, 620, 255, 300, Finish.OTTONE), Spot(2, 284, 620, 114, 300, Finish.VISCONTI))
        scene("cover-turned", 960, 411, Spot(0, 24, 30, 430, 350, Finish.VETRO), Spot(1, 470, 30, 256, 166, Finish.OTTONE), Spot(2, 742, 30, 194, 350, Finish.CARBONIO), Spot(3, 470, 214, 256, 166, Finish.CERAMICA))
        scene("main-upright", 859, 896, Spot(0, 24, 40, 480, 560, Finish.VETRO), Spot(1, 520, 40, 315, 272, Finish.AVORIO), Spot(2, 520, 328, 315, 272, Finish.CARBONIO), Spot(0, 24, 616, 811, 176, Finish.VISCONTI))
        scene("main-turned", 896, 859, Spot(0, 24, 40, 848, 330, Finish.CRISTALLO), Spot(1, 24, 386, 416, 416, Finish.OTTONE), Spot(3, 456, 386, 416, 200, Finish.ROSSO), Spot(2, 456, 602, 416, 200, Finish.SMOKE))
    }

    private fun save(b: Bitmap, f: File) = f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    companion object {
        /** Fold Widgets' own list: the cells of both screens, held each way, from one cell to the whole main screen. */
        val SIZES = listOf(192 to 164, 255 to 164, 255 to 267, 255 to 361, 128 to 267, 177 to 226, 177 to 300, 177 to 480, 385 to 226, 385 to 480, 560 to 300,
            300 to 120, 110 to 110, 86 to 86, 177 to 86, 255 to 86, 385 to 86, 480 to 120, 385 to 164, 128 to 480, 177 to 620, 420 to 260, 480 to 560,
            65 to 300, 72 to 360, 72 to 200, 96 to 380, 130 to 420, 340 to 170, 256 to 190, 248 to 184, 260 to 260, 260 to 380, 196 to 472, 196 to 220,
            430 to 536, 536 to 330, 440 to 300, 560 to 200, 795 to 176)
    }
}
