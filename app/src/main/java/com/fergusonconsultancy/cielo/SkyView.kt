package com.fergusonconsultancy.cielo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PathMeasure
import android.graphics.LinearGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.cerniera.kit.moonAt
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.OverScroller
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The whole app is one canvas, one membrane: the sky for each place, laid out for the cover screen
 * (one column) or the main screen (two columns meeting at the crease). Every motion on it is a
 * reading of a force: the finger, the fold, or the sky itself.
 */
@SuppressLint("ViewConstructor")
class SkyView(context: Context) : View(context) {

    // ---- what it shows ----
    var places: List<Place> = emptyList()
    var forecastOf: (Place) -> Forecast? = { null }
    var units = Units(false, "mph")
    var hapticsOn = true
    var concentratoOn = true
    /** Fluido: lead with what matters today. Off, the screen is as it was. */
    var arrangeOn = true
    var busy: Set<String> = emptySet()
    var failed: Set<String> = emptySet()
    var page = 0
        private set

    var onPlaces: () -> Unit = {}
    var onSettings: () -> Unit = {}
    var onRefresh: (Place) -> Unit = {}
    /** The pull has gone far enough that letting go will refresh: the activity plays the feel. */
    var onArmed: () -> Unit = {}
    /** Finding where the phone is, for the place that follows you. */
    var locating = false
    var onPage: (Int) -> Unit = {}
    /** Approdo: the weather at the next event's place, at its time, and the page that carries it. */
    var approdo: Approdo.There? = null
    var approdoPage = -1
    /** Ieri: yesterday traced under today, and the line under the glance when today runs 3° apart. */
    var ieriOn = true
    /** Tests only (debug builds): a stand-in gap, today minus yesterday, in place of the real yesterday. */
    var ieriShift: Double? = null
    /** Indomani: from sunset, tomorrow's daytime weather as one line of the glance. */
    var indomaniOn = true

    var topInset = 0f
    var bottomInset = 0f
    var leftInset = 0f
    var rightInset = 0f

    private val dp = resources.displayMetrics.density
    private val ink = Ink(context, dp)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    // ---- layout ----
    /**
     * Where the tiles go. [rows] above 0 is a fixed footprint (side by side with the day, where the
     * page must hold still as days are chosen): each day's tiles are shared out to fill it. At 0 a
     * day takes the rows it needs and the foot follows.
     */
    private class Grid(val l: Float, val r: Float, val top: Float, val tileH: Float, val across: Int, val rows: Int,
        /** Places at the foot of the glance that take the day's first tiles (the turned cover). */
        val held: List<RectF> = emptyList(),
        /** The most tiles there is room for: the first of the day's, which come most relevant first (Flex). */
        val most: Int = Int.MAX_VALUE)

    private class Lay(
        val wide: Boolean, val crease: Float,
        val aL: Float, val aR: Float, val bL: Float, val bR: Float,
        val header: RectF, val hero: RectF, val verdict: RectF, val verdictLines: List<String>,
        val curve: RectF, val plot: RectF, val week: RectF, val weekLines: List<String>, val rows: List<RectF>,
        val tiles: List<Pair<Tile, RectF>>, val foot: RectF, val placesBtn: RectF, val settingsBtn: RectF,
        val height: Float, val fig: Float,
        /** Approdo's line, the foot of the glance, when this page carries it. */
        val approdo: RectF? = null,
        /** Ieri's line, under the glance's own line, when today runs 3° or more apart from yesterday. */
        val ieri: RectF? = null,
        /** Indomani's line, between the two, from sunset. */
        val morrow: RectF? = null,
        /** The cover held sideways: what sits below the fold runs the full width, under all three columns. */
        val band: Boolean = false,
        val grid: Grid? = null,
        /** Half open: the glance and the tiles on the upright half, the day and the week on the flat one. */
        val flex: Boolean = false,
        /** The size of the glance's words, px; 0 for the usual. */
        val say: Float = 0f,
    ) {
        val byDay = HashMap<Int, List<Pair<Tile, RectF>>>()
        /** No room for a line of its own: Indomani stands where the glance's second line does. */
        var instead = false
    }

    private val lays = HashMap<String, Lay>()

    /** Whether the day on screen is one the next event has anything to say about. */
    private fun landingShows(): Boolean {
        if (day == 0) { landedOwn = false; return true }
        val t = approdo ?: return false
        val own = Approdo.isOn(t.start, places.getOrNull(page)?.let { forecastOf(it) }?.dDate?.getOrNull(day))
        if (own) landedOwn = true
        return own
    }

    private fun landsOn(i: Int) = i == approdoPage && approdo != null

    /** Yesterday's 24 hours for this forecast: the real ones, or (tests only) today's less a stand-in gap. */
    private fun yesterdayOf(f: Forecast): DoubleArray {
        if (!ieriOn) return DoubleArray(0)
        val shift = ieriShift ?: return f.yTemp
        return f.dayTemps(0).map { it - shift }.toDoubleArray()
    }

    /** Ieri's gap for this forecast now, or null when there is nothing worth a line. */
    private fun ieriOf(f: Forecast?): Ieri.Gap? = if (f == null || !ieriOn) null else Ieri.gap(f.dayTemps(0), yesterdayOf(f), f.now % 24)

    // Indomani: tomorrow's line for each place, read when the data or the minute moves, never in the
    // middle of a drawing, so the page can't shift between two frames
    private val evenings = HashMap<String, Indomani.Day>()

    private fun readEvenings(): Boolean {
        val at = System.currentTimeMillis()
        val next = if (!indomaniOn) emptyMap() else places.mapNotNull { p -> forecastOf(p)?.let { Indomani.at(it, at) }?.let { p.id to it } }.toMap()
        if (next == evenings) return false
        evenings.clear(); evenings.putAll(next)
        return true
    }

    /** The minute has moved: at sunset the line arrives, at midnight it goes, but never under a finger. */
    fun minute() {
        if (scrubHour < 0 && readEvenings()) refreshData() else invalidate()
    }

    /**
     * The longest form of Indomani's line that fits [width] beside its glyph, and whether the glyph
     * stays: on the narrowest column it is the glyph that steps aside, never a word.
     */
    private fun morrowText(d: Indomani.Day, width: Float): Pair<String, Boolean> {
        val l = Indomani.lines(d, units)
        l.firstOrNull { ink.meta.measureText(it) <= width - MARK * dp }?.let { return it to true }
        return fit(l.last(), ink.meta, width) to false
    }

    // Schiarita: the dry gap between two spells of rain, part of arranging by today. What was named
    // last for each place is remembered, so the words hold still until a new forecast moves them
    private val gapSeen = HashMap<String, Pair<Forecast, Schiarita.Gap?>>()
    private val gapHeld = HashMap<String, Schiarita.Held>()

    private fun gapOf(p: Place, f: Forecast?): Schiarita.Gap? {
        if (f == null || !arrangeOn) return null
        gapSeen[p.id]?.let { (of, g) -> if (of === f) return g }
        val g = Schiarita.gap(f, gapHeld[p.id])
        if (g != null) gapHeld[p.id] = Schiarita.hold(f, g) else gapHeld.remove(p.id)
        gapSeen[p.id] = f to g
        return g
    }

    /** The glance's second line: the dry gap when there is one, else Fluido's line for today. */
    private fun todayLine(p: Place, f: Forecast, room: Float): String {
        val g = gapOf(p, f) ?: return Today.line(f, leadOf(f), units)
        val l = Schiarita.lines(f, g)
        return l.firstOrNull { ink.meta.measureText(it) <= room } ?: l.last()
    }

    private fun key(i: Int, p: Place, f: Forecast?) = "${if (landsOn(i)) approdo?.stamp else ""}|${ieriOf(f)?.stamp}|${evenings[p.id]}|${p.id}|${f?.fetched}|$arrangeOn|$width|$height|${units.fahrenheit}|$topInset|$bottomInset|$leftInset|$rightInset|${p.id in failed}|${crease?.top}|${crease?.bottom}"

    private fun layFor(i: Int): Lay {
        val p = places[i]; val f = forecastOf(p)
        return lays.getOrPut(key(i, p, f)) { fitted(f, p.id in failed, landsOn(i) && f != null, ieriOf(f) != null, f != null && p.id in evenings).also { if (i == page) record(it) } }.also { if (lays.size > 24) lays.clear() }
    }

    /** Debug builds only (the launch test's files); a compile-time constant, so R8 drops it all from Play. */
    private val debuggable = BuildConfig.DEBUG

    /** Debug builds only: where things are, in screen pixels at rest, for the launch test to touch. */
    private fun record(L: Lay) {
        if (!debuggable) return
        fun r(x: RectF) = "[${x.left.toInt()},${x.top.toInt()},${x.right.toInt()},${x.bottom.toInt()}]"
        val json = "{\"plot\":${r(L.plot)},\"header\":${r(L.header)},\"rows\":[${L.rows.joinToString(",") { r(it) }}]," +
            "\"settings\":${r(L.settingsBtn)},\"places\":${r(L.placesBtn)},\"curve\":${r(L.curve)},\"hero\":${r(L.hero)},\"verdict\":${r(L.verdict)}," +
            "\"tiles\":[${L.tiles.joinToString(",") { r(it.second) }}],\"approdo\":${L.approdo?.let { r(it) } ?: "null"},\"ieri\":${L.ieri?.let { r(it) } ?: "null"},${gapJson(L)}\"density\":${dp}," +
            "\"flex\":${L.flex},\"crease\":${crease?.let { r(it) } ?: "null"},\"lines\":[${headBase(L.header)},${if (L.wide && !L.flex) L.week.top + capHeight(ink.label) else -1f},${if (L.band) L.curve.top + capHeight(ink.label) else -1f}]," +
            "\"view\":${height},\"bottomInset\":${bottomInset.toInt()},\"height\":${L.height.toInt()},\"wide\":${L.wide}}"
        runCatching { java.io.File(context.filesDir, "layout.json").writeText(json) }
    }

    /** For the launch test: the second line as drawn, and where the dry hours are lit. */
    private fun gapJson(L: Lay): String {
        val p = places.getOrNull(page) ?: return ""; val f = forecastOf(p) ?: return ""
        val on = gapOf(p, f)?.on(0)
        val s = L.plot.width() / 23f
        return "\"line\":\"${todayLine(p, f, L.verdict.width())}\"," +
            (evenings[p.id]?.let { "\"morrow\":\"${morrowText(it, L.verdict.width()).first}\",\"morrowAt\":${L.morrow?.let { m -> "[${m.left.toInt()},${m.top.toInt()},${m.right.toInt()},${m.bottom.toInt()}]" } ?: "null"},\"instead\":${L.instead}," } ?: "") + "\"lit\":" +
            (on?.let { "[${(L.plot.left + s * it.first).toInt()},${(L.plot.left + s * min(23, it.last)).toInt()}]" } ?: "null") + ","
    }

    /** Today's lead (rain, light or plain), read when the forecast arrives. */
    private fun leadOf(f: Forecast?): Today.Lead = if (f == null || !arrangeOn) Today.Lead.PLAIN else Today.lead(f)

    /** The day's tiles, most relevant first (Rilievo) while Fluido arranges; as they always were with it off. */
    private fun tilesFor(f: Forecast?, d: Int = 0): List<Tile> =
        if (f == null) emptyList() else if (arrangeOn) Giorno.ranked(f, d, leadOf(f)) else Giorno.tiles(f, d, Today.Lead.PLAIN)

    /** The most rows any day of the week needs at [across] to a row. */
    private fun mostRows(f: Forecast?, across: Int, held: Int = 0): Int =
        if (f == null) 0 else (0 until min(7, f.days)).maxOfOrNull { ((tilesFor(f, it).size - held).coerceAtLeast(0) + across - 1) / across } ?: 0

    /** Day [d]'s tiles, in the same place as today's. */
    private fun tilesOn(L: Lay, f: Forecast, d: Int): List<Pair<Tile, RectF>> {
        if (d == 0) return L.tiles
        val g = L.grid ?: return emptyList()
        return L.byDay.getOrPut(d) { placeTiles(tilesFor(f, d), g) }
    }

    /**
     * The line the header's words stand on: the place and "Updated" share it, and wherever columns
     * sit side by side the labels across the top (TODAY, THE WEEK) stand on it too, so the top line
     * reads straight across the glass (21 Dec 2026: the place sat about 7dp below the labels).
     */
    private fun headBase(header: RectF) = header.centerY() + capHeight(ink.heading) / 2

    /** Where a column's label block starts so its label stands on the header's line. */
    private fun labelTop(header: RectF) = headBase(header) - capHeight(ink.label)

    /** How far the foot sits from where today leaves it, moving with the day as it changes. */
    private fun footShift(L: Lay, f: Forecast?): Float {
        if (f == null || L.tiles.isEmpty() || L.flex) return 0f
        fun end(d: Int) = (tilesOn(L, f, d).lastOrNull()?.second?.bottom ?: L.tiles.last().second.bottom) - L.tiles.last().second.bottom
        val to = end(day)
        val m = morph?.value ?: return to
        return end(fromDay) + (to - end(fromDay)) * m
    }

    /**
     * Four shapes, each filling its own glass with nothing cut off at rest:
     *  - cover, portrait: one column; the whole week always sits above the fold (the curve and the
     *    gaps give way first, then the rows tighten a little);
     *  - cover, landscape (short and wide): three columns, the glance, the day and the week, side by
     *    side and each fitted to the height; a scroll brings the Now tiles in one row across the
     *    whole glass, under all three, never stacked under the week alone (19 Dec 2026);
     *  - main screen, either way round: two columns at the crease, each stretched to the foot of the
     *    glass, so no dead band is left under them.
     * Below the fold only the extras (the Now tiles, Places, Settings), reached by a scroll.
     */
    private fun layout(f: Forecast?, failedNow: Boolean, landing: Boolean = false, ieri: Boolean = false, morrow: Boolean = false): Lay {
        val w = width.toFloat(); val hh = height.toFloat()
        val avail = hh - topInset - bottomInset
        val wide = w >= 600 * dp
        val band = wide && avail < 560 * dp && w - leftInset - rightInset >= 600 * dp
        val pad = if (wide) 28 * dp else 22 * dp
        val left = leftInset + pad; val right = w - rightInset - pad
        val crease = w / 2
        val n = if (f == null) 0 else min(7, f.days)
        val kinds = tilesFor(f)
        val tileGap = 10 * dp

        val aH = if (landing) APPRODO_H * dp else 0f
        val iH = if (ieri) IERI_H * dp else 0f
        val mH = if (morrow) INDOMANI_H * dp else 0f
        ink.statement.textSize = SAY * dp
        this.crease?.takeIf { flexes() }?.let { return flexLayout(f, failedNow, it, left, right, n, kinds, aH, iH, mH) }
        if (band) return bandLayout(f, failedNow, left, right, crease, n, kinds, aH, iH, mH)

        val aL = left; val aR = if (wide) crease - pad * 0.8f else right
        val bL = if (wide) crease + pad * 0.8f else aL; val bR = right
        val aW = aR - aL; val bW = bR - bL
        // Tiles to a row from the room in their column, not from the window: three only where each
        // still gets 115dp, as on the whole main screen either way round (about 120dp) (a window just over 600dp, as in split
        // screen, has columns too narrow: three across there gave about 80dp and cut the figures)
        val acrossWide = if (bW >= 3 * 115 * dp + 2 * tileGap) 3 else 2
        var fig = 150 * dp
        var heroH = capHeight(ink.figure) + 26 * dp
        val vLines = if (f == null) wrap(statusLine(null, failedNow), ink.statement, aW, 3) else wrap(Weather.verdict(f), ink.statement, aW, 2)
        val vH = vLines.size * ink.statement.textSize * 1.22f + 10 * dp + ink.meta.textSize * 1.3f + iH + mH + aH
        val weekLines = if (f == null) emptyList() else wrap(Weather.weekLine(f), ink.body, bW, 2)
        val weekH = 22 * dp + weekLines.size * ink.body.textSize * 1.3f + 8 * dp
        val topA = topInset + 10 * dp + 44 * dp + 6 * dp + heroH + 4 * dp + vH  // header, hero, verdict

        var gapVC = 26 * dp; var plotH: Float; var gapCW = 30 * dp; var rowH = 52 * dp
        var tileH = 118 * dp; var gapNow = 26 * dp; var gapFoot = 30 * dp
        if (wide) {
            // The day fills its column to the foot of the glass
            plotH = (hh - bottomInset - 24 * dp - (topA + gapVC) - 30 * dp - 48 * dp).coerceAtLeast(190 * dp)
            // The week and its tiles likewise: rows breathe first, then the tiles, then the gaps
            val across = acrossWide
            val tileRows = mostRows(f, across)
            fun colB() = labelTop(RectF(0f, topInset + 10 * dp, 1f, topInset + 54 * dp)) + weekH + n * rowH + (if (n > 0) gapNow else 0f) +
                (if (kinds.isNotEmpty()) 22 * dp + tileRows * tileH + (tileRows - 1) * tileGap + gapFoot else 0f) + 96 * dp
            var spare = hh - bottomInset - colB()
            if (spare > 0 && n > 0) { val d = min(spare / n, 16 * dp); rowH += d; spare -= d * n }
            if (spare > 0 && tileRows > 0) { val d = min(spare / tileRows, 22 * dp); tileH += d; spare -= d * tileRows }
            if (spare > 0) { gapNow += spare / 2; gapFoot += spare / 2 }
        } else {
            plotH = 140 * dp
            // Every day of the week above the fold: the curve and gaps give way, then the rows tighten
            val limit = hh - bottomInset - 12 * dp
            var over = topA + gapVC + 30 * dp + plotH + 48 * dp + gapCW + weekH + n * rowH - limit
            if (over > 0) { val d = min(over, 44 * dp); plotH -= d; over -= d }
            if (over > 0) { val d = min(over, 22 * dp); gapVC -= d * 10 / 22; gapCW -= d * 12 / 22; over -= d }
            if (over > 0 && n > 0) { val d = min(over, n * 8 * dp); rowH -= d / n; over -= d }
            // A very short glass: the figure steps down, then the rows tighten to their floor
            if (over > 0) {
                val per = capHeight(ink.figure) / (150 * dp)
                val d = min(over, 40 * dp * per); fig -= d / per; heroH -= d; over -= d
            }
            if (over > 0 && n > 0) { val d = min(over, n * 4 * dp); rowH -= d / n; over -= d }
            // Shorter still (a pop-up window, a split, a small phone): the curve gives more, down to a
            // ribbon, then the gaps close to their floor. The week stays whole above the fold.
            if (over > 0) { val d = min(over, (plotH - 56 * dp).coerceAtLeast(0f)); plotH -= d; over -= d }
            if (over > 0) { val d = min(over, (gapVC - 8 * dp).coerceAtLeast(0f)); gapVC -= d; over -= d }
            if (over > 0) { val d = min(over, (gapCW - 10 * dp).coerceAtLeast(0f)); gapCW -= d; over -= d }
        }

        var y = topInset + 10 * dp
        val header = RectF(aL, y, aR, y + 44 * dp); y = header.bottom + 6 * dp
        val hero = RectF(aL, y, aR, y + heroH); y = hero.bottom + 4 * dp
        val verdict = RectF(aL, y, aR, y + vH); y = verdict.bottom + gapVC
        val curveTop = y
        val plot = RectF(aL, curveTop + 30 * dp, aR, curveTop + 30 * dp + plotH)
        val curve = RectF(aL, curveTop, aR, plot.bottom + 48 * dp)
        val aBottom = curve.bottom

        var yb = if (wide) labelTop(header) else curve.bottom + gapCW
        val week = RectF(bL, yb, bR, yb + weekH)
        yb = week.bottom
        val rows = (0 until n).map { RectF(bL, yb + it * rowH, bR, yb + (it + 1) * rowH) }
        yb += n * rowH + if (n > 0) gapNow else 0f
        if (!wide) yb = clearOfFold(yb, kinds, tileH)

        val across = if (wide) acrossWide else 2
        val grid = Grid(bL, bR, yb, tileH, across, if (wide) mostRows(f, across) else 0)
        val tiles = placeTiles(kinds, grid)
        if (tiles.isNotEmpty()) yb = tiles.last().second.bottom + gapFoot

        val foot = RectF(bL, yb, bR, yb + 96 * dp)
        val placesBtn = RectF(bL - 8 * dp, foot.top, bL + 90 * dp, foot.top + 44 * dp)
        val settingsBtn = RectF(placesBtn.right, foot.top, placesBtn.right + 110 * dp, foot.top + 44 * dp)
        val h = max(aBottom + 24 * dp, foot.bottom) + bottomInset
        return Lay(wide, crease, aL, aR, bL, bR, header, hero, verdict, vLines, curve, plot, week, weekLines, rows, tiles, foot, placesBtn, settingsBtn, h, fig,
            if (aH > 0f) RectF(aL, verdict.bottom - aH, aR, verdict.bottom) else null,
            if (iH > 0f) RectF(aL, verdict.bottom - aH - mH - iH, aR, verdict.bottom - aH - mH) else null,
            if (mH > 0f) RectF(aL, verdict.bottom - aH - mH, aR, verdict.bottom - aH) else null, grid = grid)
    }

    /**
     * Ieri's line is the first thing to give way: on a glass too short to keep the whole week and the
     * day in view with it (a small phone, a pop-up window), the line goes and the trace on the curve
     * stays, so nothing that matters is pushed below the fold.
     *
     * Indomani's line never gives way, and never costs anything else its place: with Ieri's gone and
     * still no room (the cover held sideways, where the two tiles at the foot of the glance would be
     * the price), it stands where the glance's second line does, and the page keeps its shape.
     */
    private fun fitted(f: Forecast?, failedNow: Boolean, landing: Boolean, ieri: Boolean, morrow: Boolean): Lay {
        if (morrow) {
            val lim = height - bottomInset + 0.5f
            val bare = layout(f, failedNow, landing)
            fun fine(L: Lay) = (L.rows.lastOrNull()?.bottom ?: 0f) <= lim && L.curve.bottom <= lim &&
                (L.grid?.held?.size ?: 0) >= (bare.grid?.held?.size ?: 0) &&
                (!L.flex || L.verdict.bottom <= (crease?.top ?: lim) - 20 * dp + 0.5f)
            if (ieri) layout(f, failedNow, landing, true, true).let { if (fine(it)) return it }
            layout(f, failedNow, landing, false, true).let { if (fine(it)) return it }
            return fitted(f, failedNow, landing, ieri, false).also { it.instead = true }
        }
        val L = layout(f, failedNow, landing, ieri)
        if (!ieri) return L
        val lim = height - bottomInset + 0.5f
        val over = (L.rows.lastOrNull()?.bottom ?: 0f) > lim || L.curve.bottom > lim && !L.wide
        return if (over) layout(f, failedNow, landing, false) else L
    }

    /**
     * Where the Now block starts on a page whose week fills the glass. Either its label and first
     * row of tiles show whole at rest, or it starts just under the glass, so a sliver of "NOW" never
     * shows beneath the last day (3 Dec 2026: it peeked under Wednesday on the cover).
     */
    private fun clearOfFold(top: Float, kinds: List<Tile>, tileH: Float): Float {
        if (kinds.isEmpty()) return top
        val hh = height.toFloat()
        val whole = top + 22 * dp + tileH <= hh - bottomInset
        return if (top < hh && !whole) hh + 6 * dp else top
    }

    /**
     * Tiles under the grid's top (which leaves room for the heading), shared out so every row fills
     * the width: five over two rows sit three then two, never three, two and a hole.
     */
    private fun placeTiles(every: List<Tile>, g: Grid): List<Pair<Tile, RectF>> {
        val all = every.take(g.most)
        if (all.isEmpty()) return emptyList()
        val first = all.take(g.held.size).mapIndexed { i, t -> t to RectF(g.held[i]) }
        val kinds = all.drop(g.held.size)
        if (kinds.isEmpty()) return first
        val gap = 10 * dp
        val rows = max((kinds.size + g.across - 1) / g.across, min(g.rows, kinds.size))
        val out = ArrayList<Pair<Tile, RectF>>(all.size).apply { addAll(first) }
        var y = g.top + 22 * dp
        for (row in 0 until rows) {
            val count = kinds.size / rows + if (row < kinds.size % rows) 1 else 0
            val tw = (g.r - g.l - gap * (count - 1)) / count
            for (i in 0 until count) { val l = g.l + i * (tw + gap); out += kinds[out.size - first.size] to RectF(l, y, l + tw, y + g.tileH) }
            y += g.tileH + gap
        }
        return out
    }

    /**
     * Half open, the crease across (Flex): the glance and the day's tiles on the upright half, read
     * from where you sit; the curve, the week and the way to Places and Settings on the flat half,
     * under the hand. Everything stands clear of the crease and there is nothing to scroll to.
     */
    private fun flexLayout(f: Forecast?, failedNow: Boolean, cr: RectF, left: Float, right: Float, n: Int, kinds: List<Tile>, aH: Float, iH: Float, mH: Float): Lay {
        val hh = height.toFloat(); val mid = width / 2f; val clear = 20 * dp
        val aL = left; val aR = mid - 22 * dp; val bL = mid + 22 * dp; val bR = right
        val aW = aR - aL; val bW = bR - bL

        // ---- the upright half ----
        val end = cr.top - clear
        val header = RectF(aL, topInset + 10 * dp, bR, topInset + 54 * dp)
        val say = 21 * dp
        ink.statement.textSize = say
        val vLines = if (f == null) wrap(statusLine(null, failedNow), ink.statement, aW, 3) else wrap(Weather.verdict(f), ink.statement, aW, 2)
        val vH = vLines.size * say * 1.22f + 10 * dp + ink.meta.textSize * 1.3f + iH + mH + aH
        val capFull = capHeight(ink.figure)
        // Italiana's 3, 4, 5, 7 and 9 hang below the line: the words start clear of the longest tail
        val hang = Rect().also { ink.figure.textSize = 150 * dp; ink.figure.getTextBounds("34579", 0, 5, it) }.bottom / (150 * dp)
        val under = 12 * dp
        val room = end - header.bottom - 4 * dp - vH
        // The figure is read from further off here, so it stands larger where the glass allows
        val fig = (150 * dp * ((room - under) / (capFull + hang * 150 * dp))).coerceIn(84 * dp, 218 * dp)
        // Never shorter than the glyph and the pair of temperatures beside it
        val heroH = max((capFull / (150 * dp) + hang) * fig + under, 106 * dp)
        val heroTop = header.bottom + (room - heroH).coerceAtLeast(0f) * 0.4f
        val hero = RectF(aL, heroTop, aR, heroTop + heroH)
        val verdict = RectF(aL, hero.bottom + 4 * dp, aR, hero.bottom + 4 * dp + vH)
        // The tiles end level with the glance's last line
        val foot0 = min(end, max(verdict.bottom, header.bottom + 22 * dp + 2 * 104 * dp + 10 * dp))
        val tileH = ((foot0 - header.bottom - 22 * dp - 10 * dp) / 2).coerceIn(100 * dp, 118 * dp)
        val across = Flex.across(bW / dp)
        val grid = Grid(bL, bR, foot0 - 2 * tileH - 32 * dp, tileH, across, 2, most = across * 2)
        val tiles = placeTiles(kinds, grid)

        // ---- the flat half ----
        val top = cr.bottom + clear; val bottom = hh - bottomInset - 10 * dp
        val curve = RectF(aL, top, aR, bottom)
        val plot = RectF(aL, top + 30 * dp, aR, bottom - 48 * dp)
        val weekLines = if (f == null) emptyList() else wrap(Weather.weekLine(f), ink.body, bW, 1)
        val week = RectF(bL, top, bR, top + 20 * dp + weekLines.size * ink.body.textSize * 1.3f + 4 * dp)
        val foot = RectF(bL, bottom - 40 * dp, bR, bottom)
        val rowH = if (n == 0) 0f else ((foot.top - 2 * dp - week.bottom) / n).coerceAtMost(50 * dp)
        val rows = (0 until n).map { RectF(bL, week.bottom + it * rowH, bR, week.bottom + (it + 1) * rowH) }
        val placesBtn = RectF(bL - 8 * dp, foot.top, bL + 72 * dp, foot.bottom)
        val settingsBtn = RectF(placesBtn.right, foot.top, placesBtn.right + 84 * dp, foot.bottom)
        return Lay(true, mid, aL, aR, bL, bR, header, hero, verdict, vLines, curve, plot, week, weekLines, rows, tiles, foot, placesBtn, settingsBtn, hh, fig,
            if (aH > 0f) RectF(aL, verdict.bottom - aH, aR, verdict.bottom) else null,
            if (iH > 0f) RectF(aL, verdict.bottom - aH - mH - iH, aR, verdict.bottom - aH - mH) else null,
            if (mH > 0f) RectF(aL, verdict.bottom - aH - mH, aR, verdict.bottom - aH) else null, grid = grid, flex = true, say = say)
    }

    /** The cover held sideways: the glance, the day and the week side by side, each fitted to the height. */
    private fun bandLayout(f: Forecast?, failedNow: Boolean, left: Float, right: Float, crease: Float, n: Int, kinds: List<Tile>, aH: Float = 0f, iH: Float = 0f, mH: Float = 0f, share: Float = 0.5f): Lay {
        val hh = height.toFloat()
        // A smaller phone turned (about 600 to 730dp): the same three columns, closer together, the week's
        // range bars shorter, and the glance's words on three lines
        val slim = right - left < 680 * dp
        val gutter = (if (slim) 20 else 30) * dp
        val total = right - left - 2 * gutter
        // The week needs its width for the range bars
        val cW = if (slim) (total - 290 * dp).coerceIn(250 * dp, 330 * dp) else max(330 * dp, total * 0.37f)
        // The glance takes half of what the week leaves when its foot holds two tiles (Rilievo), so each
        // still reads whole; otherwise the day's curve keeps the larger share
        val aW = (total - cW) * if (slim) 0.54f else if (kinds.isNotEmpty()) share else 0.44f
        val aL = left; val aR = aL + aW
        val mL = aR + gutter; val mR = right - cW - gutter
        val bL = right - cW; val bR = right
        val top = topInset + 8 * dp
        val bottom = hh - bottomInset - 10 * dp

        val header = RectF(aL, top, aR, top + 40 * dp)

        // The day, the full height of the middle column
        val curveTop = labelTop(header)
        val plotH = (bottom - curveTop - 30 * dp - 48 * dp).coerceAtLeast(110 * dp)
        val plot = RectF(mL, curveTop + 30 * dp, mR, curveTop + 30 * dp + plotH)
        val curve = RectF(mL, curveTop, mR, plot.bottom + 48 * dp)

        // The week, every day in view: the summary keeps to one line and the rows share what is left
        val weekLines = if (f == null) emptyList() else wrap(Weather.weekLine(f), ink.body, cW, 1)
        val week = RectF(bL, curveTop, bR, curveTop + 20 * dp + weekLines.size * ink.body.textSize * 1.3f + 4 * dp)
        val rowH = if (n == 0) 52 * dp else ((bottom - week.bottom) / n).coerceIn(34 * dp, 52 * dp)
        val rows = (0 until n).map { RectF(bL, week.bottom + it * rowH, bR, week.bottom + (it + 1) * rowH) }

        // The glance: name, figure, verdict; the figure gives way if the glass is very short.
        // Rilievo (21 Dec 2026, the foot of the glance stood empty): under the verdict, level with the
        // foot of the week, the day's two most relevant tiles, headed like the rest. They come only
        // where the figure can still stand at 96dp or more; on a glass too short for both, the figure
        // keeps its room and every tile stays below the fold.
        val vLines = if (f == null) wrap(statusLine(null, failedNow), ink.statement, aW, 3) else wrap(Weather.verdict(f), ink.statement, aW, if (slim) 3 else 2)
        val vH = vLines.size * ink.statement.textSize * 1.22f + 10 * dp + ink.meta.textSize * 1.3f + iH + mH + aH
        val capFull = capHeight(ink.figure)
        val heldH = 112 * dp
        val heldBottom = if (n > 0) rows.last().bottom - 6 * dp else bottom
        val glanceEnd = heldBottom - heldH - 22 * dp - 12 * dp           // its heading, then a breath above it
        val holds = kinds.isNotEmpty() && (aW - 10 * dp) / 2 >= 100 * dp && glanceEnd - header.bottom - 6 * dp - 4 * dp - vH >= 96 * dp
        val roomHero = (if (holds) glanceEnd else bottom) - header.bottom - 6 * dp - 4 * dp - vH
        val fig = (150 * dp * ((roomHero - 22 * dp) / capFull)).coerceIn(80 * dp, (if (slim) 90 else 150) * dp)
        val heroH = max(min(capFull * fig / (150 * dp) + 22 * dp, roomHero), 96 * dp)
        val hero = RectF(aL, header.bottom + 6 * dp, aR, header.bottom + 6 * dp + heroH)
        val verdict = RectF(aL, hero.bottom + 4 * dp, aR, hero.bottom + 4 * dp + vH)
        // No room for the pair after all: the curve takes back its larger share
        if (!holds && kinds.isNotEmpty() && share > 0.44f && !slim) return bandLayout(f, failedNow, left, right, crease, n, kinds, aH, iH, mH, 0.44f)
        val held = if (!holds) emptyList() else {
            val tw = (aW - 10 * dp) / 2
            listOf(RectF(aL, heldBottom - heldH, aL + tw, heldBottom), RectF(aL + tw + 10 * dp, heldBottom - heldH, aR, heldBottom))
        }
        val ends = max(week.bottom + n * rowH, max(curve.bottom, verdict.bottom))
        var yb = clearOfFold(ends + if (n > 0) 26 * dp else 0f, kinds, 112 * dp)

        // Below the fold, across the whole glass: the tiles, then Places, Settings and the credit on one line
        // (five, the usual count, or six to a row; each at least 112dp wide)
        val most = ((right - left + 10 * dp) / (122 * dp)).toInt().coerceAtLeast(1)
        val grid = Grid(left, right, yb, 112 * dp, most, mostRows(f, most, held.size), held)
        val tiles = placeTiles(kinds, grid)
        if (tiles.size > held.size) yb = tiles.last().second.bottom + 18 * dp
        val foot = RectF(left, yb, right, yb + 56 * dp)
        val placesBtn = RectF(left - 8 * dp, foot.top, left + 90 * dp, foot.top + 44 * dp)
        val settingsBtn = RectF(placesBtn.right, foot.top, placesBtn.right + 110 * dp, foot.top + 44 * dp)
        val h = max(max(curve.bottom, verdict.bottom) + 10 * dp, foot.bottom) + bottomInset
        return Lay(true, crease, aL, aR, bL, bR, header, hero, verdict, vLines, curve, plot, week, weekLines, rows, tiles, foot, placesBtn, settingsBtn, h, fig,
            if (aH > 0f) RectF(aL, verdict.bottom - aH, aR, verdict.bottom) else null,
            if (iH > 0f) RectF(aL, verdict.bottom - aH - mH - iH, aR, verdict.bottom - aH - mH) else null,
            if (mH > 0f) RectF(aL, verdict.bottom - aH - mH, aR, verdict.bottom - aH) else null, band = true, grid = grid)
    }

    // ---- flex mode ----
    /** Where the crease runs across this view while the phone stands half open; null when it doesn't. */
    var crease: RectF? = null
        private set

    private fun flexes(): Boolean {
        val c = crease ?: return false
        return Flex.fits(width / dp, (c.top - topInset) / dp, (height - bottomInset - c.bottom) / dp)
    }

    /**
     * The phone came to stand half open, or left it. The page gathers out of the crease, up onto the
     * upright half and down onto the flat one, in one deceleration; the day's line and its sun are
     * already there, so nothing draws or clicks a second time.
     */
    fun pose(at: RectF?) {
        if (at == crease) return
        val was = flexes()
        crease = at
        lays.clear()
        if (flexes() != was) {
            endScrub()
            scroll = 0f; scroller.forceFinished(true)
            // An entrance already playing (Cielo just opened, or the phone just unfolded) carries on
            if (entrance == null && pendingFold == null && places.isNotEmpty() && width > 0) {
                fromCrease = true; ornament = 1f; airArrive = false; regather = true
                entrance = Tween(440f)
            }
        }
        scroll = scroll.coerceIn(0f, maxScroll())
        describe(); invalidate()
    }

    // ---- motion state ----
    private var scroll = 0f
    private val scroller = OverScroller(context)
    private val pull = Spring(0f, stiffness = 220f, damping = 19f)      // soft: the membrane may swell past and settle
    private var pullRaw = 0f
    private var armed = false
    private val pageX = Spring(0f, stiffness = 300f, damping = 34.6f)    // rigid: critically damped, no bounce
    private var dotsUntil = 0L
    private val bump = Spring(0f, stiffness = 320f, damping = 20f, eps = 0.002f)
    private var scrubX = -1f
    private var scrubHour = -1
    private val calm = Spring(1f, stiffness = 180f, damping = 26f, eps = 0.002f)  // Concentrato: 1 is full ornament
    private val bask = Spring(0f, stiffness = 260f, damping = 26f, eps = 0.002f)  // Schiarita: the light gathers under a finger in the gap
    private var movedAt = 0L
    private val ghost = Spring(1f, stiffness = 240f, damping = 31f, eps = 0.002f)  // Ieri: yesterday shows under today only
    // Approdo: the event's line shows on today and on the event's own day, and leaves on any other
    private val landed = Spring(1f, stiffness = 240f, damping = 31f, eps = 0.002f)
    private var landedOwn = false       // on the event's own day the line needs no "tomorrow"
    private var day = 0
    private var fromDay = 0             // Giorno: whose tiles are leaving while the day changes
    private var morph: Tween? = null
    private var fromFrac: FloatArray? = null
    private var pressed = -1
    private val press = Spring(0f, stiffness = 420f, damping = 22f, eps = 0.002f)

    // The fold's entrance: where content comes from, and the one climax at its end
    private var entrance: Tween? = null
    private var fromCrease = false
    private var regather = false        // Flex: the page only moves; the line and the sun stay as they are
    private var ornament = 1f
    private val sun = Spring(1f, stiffness = 300f, damping = 13f, eps = 0.002f)
    private var sunKicked = true
    private var pendingFold: Pair<Boolean, Float>? = null
    private var lastW = 0

    // Aria: the air outside bends the entrance (Aria.kt). [air] is read at each entrance and also
    // shapes the seated mark (moon at night, glow under cloud); [airArrive] is true only for a
    // session's arrival, when the wind and rain move the pieces themselves
    var ariaOn = true
    /** Tests only, debug builds: stands in for the air (Aria.parse). */
    var ariaInject: Aria.Air? = null
    private var air: Aria.Air? = null
    private var airArrive = false
    private val weight = Spring(0f, stiffness = 120f, damping = 11f, eps = 0.002f)  // soft: rain's sag lifts and settles
    private val beadAt = FloatArray(24) { -1f }    // when the line passed each hour, ms into the entrance
    private val moonPath = Path()
    private var moonKey = ""
    private var moonLit = 0.0
    private var moonLimb = 90.0

    private data class Arrive(val dx: Float, val a: Float, val dy: Float)

    private fun airNow(): Aria.Air? {
        val p = places.getOrNull(page) ?: return null
        val f = forecastOf(p) ?: return null
        return ariaInject ?: Aria.of(p, f)
    }

    /** Reads the air for an entrance; the moon seats slower and softer than the sun. */
    private fun readAir(arriving: Boolean) {
        air = airNow()
        val a = air
        airArrive = arriving && ariaOn && a != null && !a.still && !Aria.animationsOff(context)
        if (a?.night == true) { sun.stiffness = 170f; sun.damping = 12f } else { sun.stiffness = 300f; sun.damping = 13f }
        beadAt.fill(-1f)
        weight.snap(if (airArrive && (a?.rain ?: 0f) > 0f) 1f else 0f)
    }

    private var last = 0L

    fun setPage(i: Int, animate: Boolean = false) {
        val target = i.coerceIn(0, max(0, places.size - 1))
        if (animate && target != page && width > 0) pageX.snap(pageX.x + (target - page) * width.toFloat())
        page = target
        pageX.to(0f)
        day = 0; morph = null; fromFrac = null
        scroll = scroll.coerceAtMost(maxScroll())
        dotsUntil = SystemClock.uptimeMillis() + 1600
        describe(); invalidate()
    }

    /** Data changed: drop cached layouts, keep the reading position. */
    fun refreshData() {
        lays.clear()
        readEvenings()
        page = page.coerceIn(0, max(0, places.size - 1))
        scroll = scroll.coerceIn(0f, maxScroll())
        describe(); invalidate()
    }

    /**
     * The phone folded or unfolded. [speed] is 0 for a slow fold, 1 for a fast one. Content comes
     * from the hinge: out of the crease when opening, in from the cover's left edge when closing.
     */
    fun folded(open: Boolean, speed: Float) {
        pendingFold = open to (if (concentratoOn) speed else 0f)
        // The new size usually arrives just after; if it doesn't (the same width), start anyway
        postDelayed({ startFold() }, 160)
    }

    private fun startFold() {
        val (open, speed) = pendingFold ?: return
        pendingFold = null
        fromCrease = open; regather = false
        ornament = 1f - 0.75f * speed
        entrance = Tween(440f * (1f - 0.35f * speed))
        readAir(arriving = false)
        sunKicked = false; sun.snap(0f)
        scroll = 0f; scroller.forceFinished(true)
        invalidate()
    }

    /**
     * A session's arrival (first data on screen, or back after half an hour away): a short rise,
     * with the light already there on the first frame, shaped by the air outside (Aria).
     */
    fun arrive() {
        fromCrease = false; regather = false; ornament = 1f
        scroll = 0f; scroller.forceFinished(true)
        entrance = Tween(420f)
        readAir(arriving = true)
        sunKicked = false; sun.snap(0f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        lays.clear()
        scroll = scroll.coerceIn(0f, maxScroll())
        if (pendingFold != null) startFold()
        lastW = w
    }

    private fun maxScroll(): Float = if (places.isEmpty() || height == 0) 0f else layFor(page).let { L -> max(0f, L.height + footShift(L, forecastOf(places[page])) - height) }

    // ---- drawing ----
    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1000f).coerceIn(0.001f, 0.05f)
        last = now
        var moving = false
        if (scroller.computeScrollOffset()) { scroll = scroller.currY.toFloat(); moving = true; feelSpeed(abs(scroller.currVelocity) / 1000f) }
        moving = pull.step(dt) or moving
        moving = pageX.step(dt) or moving
        moving = bump.step(dt) or moving
        moving = press.step(dt) or moving
        moving = sun.step(dt) or moving
        // A finger resting on the curve brings the words back (Schiarita), as letting go does
        val resting = mode == Mode.SCRUB && now - movedAt > 110
        if (scroller.isFinished && (mode == Mode.NONE || resting)) calm.to(1f)
        if (mode == Mode.SCRUB && calm.target < 1f) moving = true
        moving = bask.step(dt) or moving
        moving = calm.step(dt) or moving
        ghost.to(if (day == 0) 1f else 0f)
        moving = ghost.step(dt) or moving
        landed.to(if (landingShows()) 1f else 0f)
        moving = landed.step(dt) or moving
        moving = weight.step(dt) or moving
        // Rain's beads keep landing after the line has drawn, and haze resolves the last pieces later,
        // so those arrivals run a little longer before the entrance lets go
        val end = if (!airArrive) 900f else max(if ((air?.rain ?: 0f) > 0f) 1400f else 900f, 900f + 520f * (air?.haze ?: 0f))
        entrance?.let { if (it.over(end)) entrance = null else moving = true }
        morph?.let {
            if (it.done) { morph = null; fromFrac = null } else moving = true
            // A day with fewer tiles makes the page shorter: the end of it stays in hand
            if (scroller.isFinished && mode == Mode.NONE) scroll = scroll.coerceAtMost(maxScroll())
        }
        if (now < dotsUntil) moving = true
        if (refreshing()) moving = true

        c.drawColor(Palette.GROUND)
        if (places.isEmpty()) return
        val w = width.toFloat()
        val prog = (-pageX.x / w)  // where the swipe sits between this page (0) and the next (±1)
        val neighbour = page + if (prog > 0) 1 else -1

        // The light: each place's own sky, crossfading as you travel between them
        val lA = Light.of(places[page], forecastOf(places[page]))
        // The light wakes with a brief flare; cloud holds the flare back (Aria)
        val flare = if (regather) 0f else 0.25f * ornament * (if (ariaOn) 1f - 0.8f * (air?.veil ?: 0f) else 1f)
        val wake = entrance?.let { 0.6f + 0.4f * it.at(0f, 700f) + flare * (1f - it.at(260f, 640f)) * it.at(0f, 260f) } ?: 1f
        val lB = if (neighbour in places.indices && abs(prog) > 0.001f) Light.of(places[neighbour], forecastOf(places[neighbour])) else null
        val kA = (1f - abs(prog).coerceAtMost(1f)) * wake; val kB = abs(prog).coerceAtMost(1f)
        val fold = crease?.top?.takeIf { flexes() }
        if (fold == null) {
            lA.draw(c, 0f, w, height.toFloat(), kA)
            lB?.draw(c, 0f, w, height.toFloat(), kB)
        } else {
            // Half open: the upright half is all sky, and its light is out by the crease
            lA.drawFlex(c, w, fold, kA); lB?.drawFlex(c, w, fold, kB)
            if (duskAt != fold) { duskAt = fold; dusk.shader = LinearGradient(0f, fold * Light.FADE, 0f, fold, alpha(Palette.GROUND, 0f), Palette.GROUND, Shader.TileMode.CLAMP) }
            c.drawRect(0f, fold * Light.FADE, w, fold + 1f, dusk)
        }

        drawPage(c, page, pageX.x, prog)
        if (neighbour in places.indices && abs(prog) > 0.001f)
            drawPage(c, neighbour, pageX.x + (neighbour - page) * w, prog)

        drawPull(c)
        if (moving) { postInvalidateOnAnimation(); if (BuildConfig.DEBUG) sayAwake(now) }
    }

    private var saidAt = 0L

    /** For the launch test, debug builds only: once a second, what keeps the page drawing (Job 59). */
    private fun sayAwake(now: Long) {
        if (now - saidAt < 1000) return
        saidAt = now
        val why = listOfNotNull(
            "loading".takeIf { refreshing() }, "scrolling".takeIf { !scroller.isFinished }, "entrance".takeIf { entrance != null },
            "morph".takeIf { morph != null }, "dots".takeIf { now < dotsUntil }, "finger".takeIf { mode != Mode.NONE },
        ) + listOf("pull" to pull, "page" to pageX, "bump" to bump, "press" to press, "sun" to sun, "bask" to bask, "calm" to calm,
            "ghost" to ghost, "landed" to landed, "weight" to weight).filter { it.second.moving }.map { it.first }
        android.util.Log.i("CieloAwake", why.joinToString(" ").ifEmpty { "settling" })
    }

    private val dusk = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var duskAt = -1f

    /** Lower pieces lag mid-swipe, so the page stretches like a membrane and gathers as it lands. */
    private fun lag(depth: Float, prog: Float): Float {
        val p = abs(prog).coerceAtMost(1f)
        return -Math.signum(prog) * width * 0.16f * depth * 4f * p * (1f - p)
    }

    private fun drawPage(c: Canvas, i: Int, baseX: Float, prog: Float) {
        val p = places[i]
        val f = forecastOf(p)
        val L = layFor(i)
        val current = i == page
        val k = calm.x
        val ent = entrance
        ink.statement.textSize = if (L.say > 0f) L.say else SAY * dp
        // Quiet print standing on the upright half's light is lifted just enough to read
        val lit = if (L.flex) Light.of(p, f) else null
        fun quiet(x: Float, y: Float) = lit?.let { Flex.legible(Palette.MUTED, Palette.IVORY, it.under(x, y, width.toFloat(), crease?.top ?: 1f)) } ?: Palette.MUTED

        // Entrance offset and opacity for the piece at [order] in column [col] (0 left, 1 right)
        // [low]: on the flat half of a half-open phone, where pieces come down out of the crease
        fun enter(order: Int, col: Int, low: Boolean = false): Arrive {
            val e = ent ?: return Arrive(0f, 1f, 0f)
            val t = e.at(order * 38f * ornament, 440f)
            val d = 30 * dp * (1f - t)
            if (regather && L.flex) return Arrive(0f, t, if (low) -d else d)
            var dx = when {
                !fromCrease -> 0f
                L.wide && col == 0 -> d
                else -> -d
            }
            var dy = 0f
            var alpha = t
            val a = if (airArrive && current) air else null
            if (a != null) {
                // Aria, wind: each piece leaves from upwind and drifts into place, the page leaning a
                // little more the lower a piece sits; gusts carry it a touch past before it settles
                val lean = 0.55f + 0.45f * min(order, 8) / 8f
                val off = (1f - t) * (1f - 1.8f * a.gust * t * t)
                val amp = 38 * dp * ornament * lean
                dx -= a.dx * amp * off
                dy -= a.dy * amp * off * 0.6f
                // Haze: pieces resolve later and more slowly, the way things come out of fog
                if (a.haze > 0f) alpha = e.at(order * 38f * ornament + 90f * a.haze, 440f * (1f + 0.7f * a.haze))
            }
            return Arrive(dx, alpha, dy)
        }

        fun yOf(top: Float) = -scroll + pull.x * (1f - 0.5f * (top / L.height).coerceIn(0f, 1f))

        // ---- header ----
        run {
            val (ex, ea, ey) = enter(0, 0)
            val save = c.save()
            c.translate(baseX + ex + lag(0f, prog), ey + yOf(L.header.top))
            val r = L.header
            ink.heading.color = alpha(Palette.IVORY, ea)
            val name = fit(p.name, ink.heading, (r.width() * 0.6f))
            val base = headBase(r)
            val cy = base - capHeight(ink.heading) / 2
            c.drawText(name, r.left, base, ink.heading)
            val nw = ink.heading.measureText(name)
            // A fine chevron: the name opens the places
            line.strokeWidth = 1.4f * dp; line.color = alpha(Palette.MUTED, ea)
            val chx = r.left + nw + 9 * dp
            c.drawLine(chx, cy - 2 * dp, chx + 4 * dp, cy + 2 * dp, line)
            c.drawLine(chx + 4 * dp, cy + 2 * dp, chx + 8 * dp, cy - 2 * dp, line)
            // Where you are among the places, only while travelling (Giulietta)
            val dots = if (places.size > 1) {
                val t = SystemClock.uptimeMillis()
                if (abs(pageX.x) > 1f || t < dotsUntil) 1f else 0f
            } else 0f
            if (dots > 0f && current) {
                for (j in places.indices) {
                    fill.color = alpha(if (j == page) Palette.CHAMPAGNE else Palette.ASLEEP, ea)
                    c.drawCircle(chx + 22 * dp + j * 9 * dp, cy, 2.4f * dp, fill)
                }
            }
            // Never over the place's name: in a slim column the hour alone, or nothing
            val space = r.right - (chx + 8 * dp) - 10 * dp
            val stamp = statusStamp(p, f).let { s -> listOf(s, s.removePrefix("Updated "), s.substringAfter(" · ", "")) }.firstOrNull { ink.meta.measureText(it) <= space } ?: ""
            ink.meta.color = alpha(quiet(r.right - 40 * dp, base), ea * (0.25f + 0.75f * k))
            c.drawText(stamp, r.right - ink.meta.measureText(stamp), base, ink.meta)
            c.restoreToCount(save)
        }

        if (f == null) {
            val (ex, ea, ey) = enter(1, 0)
            val save = c.save()
            c.translate(baseX + ex + lag(0.3f, prog), ey + yOf(L.verdict.top))
            ink.statement.color = alpha(Palette.IVORY, 0.85f * ea)
            L.verdictLines.forEachIndexed { n, s -> c.drawText(s, L.aL, L.verdict.top + capHeight(ink.statement) + n * ink.statement.textSize * 1.22f, ink.statement) }
            c.restoreToCount(save)
            return
        }

        val scrubbing = current && scrubHour >= 0
        val hourIdx = if (scrubbing) day * 24 + scrubHour else f.now
        val atNow = !scrubbing && day == 0

        // ---- hero: the one large figure ----
        run {
            val (ex, ea, ey) = enter(1, 0)
            val save = c.save()
            c.translate(baseX + ex + lag(0.25f, prog), ey + yOf(L.hero.top))
            val r = L.hero
            val tempC = if (atNow) f.temp else if (scrubbing) f.hTemp.getOrElse(hourIdx) { f.temp } else f.dMax.getOrElse(day) { f.temp }
            val s = units.t(tempC).removeSuffix("°")
            val fig = ink.figure
            fig.color = alpha(Palette.IVORY, ea)
            var size = L.fig
            fig.textSize = size
            // The day's range, under the glyph
            val hi = units.t(f.dMax.getOrElse(day) { Double.NaN }); val lo = units.t(f.dMin.getOrElse(day) { Double.NaN })
            // A slim column (a small phone turned): a smaller glyph, and the figure gives way to whichever is
            // wider beside it, the glyph or the range, so the two never meet
            val slim = r.width() < 190 * dp && !L.flex
            val beside = max(40 * dp, ink.figures.measureText(hi) + 8 * dp + ink.meta.measureText(lo))
            val room = r.width() - if (slim) beside + 14 * dp else 110 * dp
            while (fig.measureText(s) + (if (slim) size * 0.14f else 0f) > room && size > (if (slim) 40 else 56) * dp) { size -= (if (slim) 2 else 6) * dp; fig.textSize = size }
            val ch = capHeight(fig)
            c.drawText(s, r.left - 4 * dp, r.top + ch, fig)
            // The degree: a fine ring at cap height, in the figure's own stroke weight. Italiana's
            // own degree sign is drawn at display size and floats loose of the numerals
            val ring = size * 0.052f
            line.strokeWidth = size * 0.0105f; line.color = alpha(Palette.IVORY, ea)
            c.drawCircle(r.left - 4 * dp + fig.measureText(s) + size * 0.03f + ring, r.top + ring + line.strokeWidth, ring, line)
            // Half open, the glyph stands beside the figure, clear of the widest the day will show, so it
            // holds still as a finger travels the hours
            val g = (if (L.flex) 76 else if (slim) 40 else 60) * dp
            val gR = if (!L.flex) r.right else {
                val most = (f.dayTemps(day).toList() + listOf(f.temp, f.dMax.getOrElse(day) { f.temp })).filter { !it.isNaN() }
                    .maxOfOrNull { fig.measureText(units.t(it).removeSuffix("°")) } ?: 0f
                min(r.right, r.left - 4 * dp + most + size * 0.2f + 14 * dp + g)
            }
            fig.textSize = 150 * dp
            val code = if (atNow) f.code else if (scrubbing) f.hCode.getOrElse(hourIdx) { f.code } else f.dCode.getOrElse(day) { f.code }
            val isDay = if (atNow) f.isDay else if (scrubbing) f.hDay.getOrElse(hourIdx) { true } else true
            Glyphs.draw(c, Weather.describe(code).second, isDay, gR - g / 2, r.top + g * 0.5f, g, dp, ea)
            ink.figures.color = alpha(Palette.IVORY, ea); ink.meta.color = alpha(quiet(gR - g / 2, r.top + g + 22 * dp), ea)
            val yRange = r.top + g + 22 * dp
            val loW = ink.meta.measureText(lo)
            // Beside the figure the pair centres under the glyph; else it keeps to the column's edge
            val pR = if (L.flex) gR - g / 2 + (loW + 8 * dp + ink.figures.measureText(hi)) / 2 else gR
            c.drawText(lo, pR - loW, yRange, ink.meta)
            c.drawText(hi, pR - loW - 8 * dp - ink.figures.measureText(hi), yRange, ink.figures)
            c.restoreToCount(save)
        }

        // ---- verdict: the glance ----
        run {
            val (ex, ea, ey) = enter(2, 0)
            val save = c.save()
            c.translate(baseX + ex + lag(0.4f, prog), ey + yOf(L.verdict.top))
            val r = L.verdict
            val lines: List<String>
            val sub: String
            if (scrubbing) {
                val words = Weather.describe(f.hCode.getOrElse(hourIdx) { f.code }, f.hDay.getOrElse(hourIdx) { true }).first
                val rain = f.hRain.getOrElse(hourIdx) { 0 }
                lines = wrap(if (rain >= 20) "$words, $rain% chance of rain" else words, ink.statement, r.width(), 2)
                sub = "At ${f.hourOf(hourIdx)} " + (if (day == 0) "today" else "on " + Weather.dayName(f.dDate[day], day, short = false))
            } else if (day > 0) {
                val words = Weather.describe(f.dCode.getOrElse(day) { 3 }).first
                val rain = f.dRain.getOrElse(day) { 0 }
                lines = wrap(if (rain >= 20) "$words, $rain% chance of rain" else words, ink.statement, r.width(), 2)
                sub = Weather.dayName(f.dDate[day], day, short = false) + " · high and low"
            } else {
                lines = L.verdictLines
                // Fluido: one plain line, written for what today is about
                // Schiarita: on a broken day, the dry hours between the rain instead
                sub = todayLine(p, f, r.width())
            }
            // Sliding fast leaves the line and its light; the words come back as the finger rests
            val wa = if (scrubbing) ea * (0.2f + 0.8f * k) else ea
            ink.statement.color = alpha(Palette.IVORY, wa)
            var y = r.top + capHeight(ink.statement)
            lines.forEach { s -> c.drawText(s, r.left, y, ink.statement); y += ink.statement.textSize * 1.22f }
            // The dry gap is an answer, not a caption: set in ivory, as the lines under it are
            val named = !scrubbing && day == 0 && gapOf(p, f) != null
            ink.meta.color = if (named) alpha(Palette.IVORY, 0.9f * wa) else alpha(quiet(r.left + 60 * dp, y), wa)
            val subY = y - ink.statement.textSize * 1.22f + ink.meta.textSize * 1.3f + 10 * dp
            val morrow = evenings[p.id]
            if (L.instead && morrow != null && !scrubbing && day == 0) drawMorrow(c, r.left, r.right, subY, morrow, wa)
            else {
                // A narrow column (the cover held sideways) drops "feels" before it cuts a word
                val subFit = if (ink.meta.measureText(sub) <= r.width()) sub else fit(sub.substringBefore(" · feels"), ink.meta, r.width())
                c.drawText(subFit, r.left, subY, ink.meta)
            }
            L.ieri?.let { a -> ieriOf(f)?.let { g -> drawIeri(c, a, g, ea * ghost.x * (if (scrubbing) 0f else 1f)) } }
            // Indomani steps out with Ieri: a chosen day speaks for itself, tomorrow included
            L.morrow?.let { a -> morrow?.let { drawMorrow(c, a.left, a.right, a.bottom - 6 * dp, it, ea * ghost.x.coerceIn(0f, 1f) * (if (scrubbing) 0f else 1f)) } }
            L.approdo?.let { a -> approdo?.let { t ->
                // Where Ieri's and Indomani's lines have stepped out (any day but today), this one closes up the gap
                val up = ((if (L.ieri != null) IERI_H else 0f) + (if (L.morrow != null) INDOMANI_H else 0f)) * dp * (1f - ghost.x.coerceIn(0f, 1f))
                val s2 = c.save(); c.translate(0f, -up)
                drawApprodo(c, a, t, ea * landed.x.coerceIn(0f, 1f))
                c.restoreToCount(s2)
            } }
            c.restoreToCount(save)
        }

        // ---- the day curve ----
        run {
            val (ex, ea, ey) = enter(if (L.flex) 0 else 3, 0, low = true)
            val save = c.save()
            c.translate(baseX + ex + lag(0.6f, prog), ey + yOf(L.curve.top))
            drawCurve(c, L, p, f, current, ea, k)
            c.restoreToCount(save)
        }

        // ---- the week ----
        run {
            val (ex, ea, ey) = enter(if (L.wide) 0 else 4, 1, low = true)
            val save = c.save()
            c.translate(baseX + ex + lag(if (L.wide) 0.1f else 0.75f, prog), ey + yOf(L.week.top))
            ink.label.color = alpha(Palette.MUTED, ea * (0.25f + 0.75f * k))
            c.drawText("THE WEEK", L.week.left, L.week.top + capHeight(ink.label), ink.label)
            ink.body.color = alpha(Palette.IVORY, 0.78f * ea)
            var y = L.week.top + 22 * dp + capHeight(ink.body)
            L.weekLines.forEach { s -> c.drawText(s, L.week.left, y, ink.body); y += ink.body.textSize * 1.3f }
            c.restoreToCount(save)
        }
        val wMin = (0 until L.rows.size).minOfOrNull { f.dMin.getOrElse(it) { 0.0 } } ?: 0.0
        val wMax = (0 until L.rows.size).maxOfOrNull { f.dMax.getOrElse(it) { 1.0 } } ?: 1.0
        L.rows.forEachIndexed { n, r ->
            val (ex, ea, ey) = enter((if (L.wide) 1 else 5) + n, 1, low = true)
            val save = c.save()
            c.translate(baseX + ex + lag(if (L.wide) 0.15f + n * 0.05f else 0.8f + n * 0.03f, prog), ey + yOf(r.top))
            if (current && n == pressed && press.x > 0.001f) {
                val s = 1f - 0.018f * press.x
                c.scale(s, s, r.centerX(), r.centerY())
            }
            drawRow(c, r, f, n, n == day, wMin, wMax, ea, k)
            c.restoreToCount(save)
        }

        // ---- the tiles: now, or the chosen day (Giorno) ----
        if (L.tiles.isNotEmpty()) {
            val base = if (L.flex) 0 else (if (L.wide) 2 else 6) + L.rows.size / 2
            val m = morph?.value ?: 1f
            val to = tilesOn(L, f, day)
            val from = if (m < 1f) tilesOn(L, f, fromDay) else null
            // The old words go before the new ones come, so the two are never read through each other
            val gone = if (from == null) 0f else (1f - 2.2f * m).coerceIn(0f, 1f)
            val come = if (from == null) 1f else ((m - 0.45f) / 0.55f).coerceIn(0f, 1f)
            val (ex0, ea0, ey0) = enter(base, 1)
            val first = L.tiles.first().second
            val save0 = c.save()
            c.translate(baseX + ex0 + lag(0.85f, prog), ey0 + yOf(first.top))
            val hy = first.top - 22 * dp + capHeight(ink.label)
            val ha = ea0 * (0.25f + 0.75f * k)
            if (gone > 0f) { ink.label.color = alpha(Palette.MUTED, ha * gone); c.drawText(Giorno.heading(f, fromDay), first.left, hy, ink.label) }
            ink.label.color = alpha(Palette.MUTED, ha * come)
            c.drawText(Giorno.heading(f, day), first.left, hy, ink.label)
            c.restoreToCount(save0)
            // With two held at the foot of the glance, the rest below the fold carry the heading too
            val held = L.grid?.held?.size ?: 0
            L.tiles.getOrNull(held)?.second?.takeIf { held > 0 }?.let { s0 ->
                val sv = c.save()
                c.translate(baseX + ex0 + lag(0.85f, prog), ey0 + yOf(s0.top))
                val sy = s0.top - 22 * dp + capHeight(ink.label)
                if (gone > 0f) { ink.label.color = alpha(Palette.MUTED, ha * gone); c.drawText(Giorno.heading(f, fromDay), s0.left, sy, ink.label) }
                ink.label.color = alpha(Palette.MUTED, ha * come)
                c.drawText(Giorno.heading(f, day), s0.left, sy, ink.label)
                c.restoreToCount(sv)
            }
            for (n in 0 until max(to.size, from?.size ?: 0)) {
                val b = to.getOrNull(n); val a = from?.getOrNull(n)
                val rb = b?.second ?: a!!.second; val ra = a?.second ?: rb
                // The tile itself stays and reshapes; only one without a partner comes or goes
                val box = RectF(ra.left + (rb.left - ra.left) * m, ra.top + (rb.top - ra.top) * m, ra.right + (rb.right - ra.right) * m, ra.bottom + (rb.bottom - ra.bottom) * m)
                val there = if (b == null) 1f - m else if (from != null && a == null) m else 1f
                val (ex, ea, ey) = enter(base + 1 + n / 2, 1)
                val save = c.save()
                c.translate(baseX + ex + lag(0.9f, prog), ey + yOf(box.top))
                fill.color = alpha(Palette.SURFACE, ea * there)
                c.drawRoundRect(box, 22 * dp, 22 * dp, fill)
                fun words(kind: Tile, own: RectF, d: Int, a0: Float) {
                    if (a0 < 0.01f) return
                    drawTile(c, kind, RectF(box.left, box.top, box.left + own.width(), box.top + own.height()), f, d, ea * a0, k)
                }
                if (a != null) words(a.first, a.second, fromDay, gone)
                if (b != null) words(b.first, b.second, day, come)
                c.restoreToCount(save)
            }
        }

        // ---- foot ----
        run {
            val (ex, ea, ey) = enter(if (L.flex) 8 else 12, 1, low = true)
            val save = c.save()
            c.translate(baseX + ex + lag(1f, prog), ey + yOf(L.foot.top) + footShift(L, f))
            ink.primary.color = alpha(Palette.CHAMPAGNE, ea)
            val y = L.placesBtn.centerY() + capHeight(ink.primary) / 2
            c.drawText("Places", L.placesBtn.left + 8 * dp, y, ink.primary)
            c.drawText("Settings", L.settingsBtn.left + 8 * dp, y, ink.primary)
            ink.meta.color = alpha(Palette.FAINT, ea)
            var credit = "Weather data by Open-Meteo.com"
            // On a narrower half the source alone; the whole line and its licence are in Settings
            if (L.flex && L.foot.right - ink.meta.measureText(credit) < L.settingsBtn.right) credit = "Open-Meteo.com"
            if (L.band || L.flex) c.drawText(credit, L.foot.right - ink.meta.measureText(credit), L.placesBtn.centerY() + capHeight(ink.meta) / 2, ink.meta)
            else c.drawText(credit, L.foot.left, L.foot.top + 66 * dp, ink.meta)
            c.restoreToCount(save)
        }
        ink.primary.color = Palette.IVORY
    }

    /**
     * Approdo: one line at the foot of the glance, the sky's glyph then the words:
     * "Manchester at 14:00 · 9°, light rain, 70% chance". The longest form that fits is drawn.
     */
    private fun drawApprodo(c: Canvas, a: RectF, t: Approdo.There, ea: Float) {
        if (ea < 0.01f) return
        val (words, sky) = Weather.describe(t.code, t.isDay)
        val g = 15 * dp
        val base = a.bottom - 6 * dp
        Glyphs.draw(c, sky, t.isDay, a.left + g / 2, base - capHeight(ink.meta) / 2, g, dp, ea)
        val x = a.left + g + 8 * dp
        val room = a.right - x
        val on = if (landedOwn) "" else Approdo.dayWord(t.start, System.currentTimeMillis())
        val options = Approdo.lines(t.placeName, on, Approdo.clock(t.start), units.t(t.temp), words, t.rain)
        val s = options.firstOrNull { ink.meta.measureText(it) <= room } ?: fit(options.last(), ink.meta, room)
        ink.meta.color = alpha(Palette.IVORY, 0.82f * ea)
        c.drawText(s, x, base, ink.meta)
        ink.meta.color = Palette.MUTED
    }

    /**
     * Indomani: tomorrow's daylight in one line, its sky's glyph then the words, standing on [base]:
     * "Tomorrow 9° · rain likely from 13:00". The glyph is always the day's, never a moon.
     */
    private fun drawMorrow(c: Canvas, left: Float, right: Float, base: Float, d: Indomani.Day, ea: Float) {
        if (ea < 0.01f) return
        val g = 15 * dp
        val (words, marked) = morrowText(d, right - left)
        if (marked) Glyphs.draw(c, d.sky, true, left + g / 2, base - capHeight(ink.meta) / 2, g, dp, ea)
        val x = if (marked) left + MARK * dp else left
        ink.meta.color = alpha(Palette.IVORY, 0.82f * ea)
        c.drawText(words, x, base, ink.meta)
        ink.meta.color = Palette.MUTED
    }

    /**
     * Ieri: one line under the glance's own, "4° colder than yesterday this morning". It opens with
     * the curve's own key in miniature: yesterday's stippled trace and today's line, today's set
     * below for colder and above for warmer, so the words and the panel below read as one thing.
     */
    private fun drawIeri(c: Canvas, a: RectF, g: Ieri.Gap, ea: Float) {
        if (ea < 0.01f) return
        val w = 15 * dp
        val base = a.bottom - 6 * dp
        val mid = base - capHeight(ink.meta) / 2
        val dir = if (g.colder) 1f else -1f
        val yY = mid - 2.6f * dp * dir; val tY = mid + 2.6f * dp * dir
        fill.color = alpha(Palette.IVORY, 0.55f * ea)
        for (k in 0 until 4) c.drawCircle(a.left + 1.2f * dp + k * (w - 2.4f * dp) / 3f, yY, 0.95f * dp, fill)
        line.strokeWidth = 1.5f * dp; line.color = alpha(Palette.IVORY, 0.9f * ea)
        c.drawLine(a.left + 0.75f * dp, tY, a.left + w - 0.75f * dp, tY, line)
        val x = a.left + w + 8 * dp
        val room = a.right - x
        val options = Ieri.lines(g, units.fahrenheit)
        val s = options.firstOrNull { ink.meta.measureText(it) <= room } ?: fit(options.last(), ink.meta, room)
        ink.meta.color = alpha(Palette.IVORY, 0.82f * ea)
        c.drawText(s, x, base, ink.meta)
        ink.meta.color = Palette.MUTED
    }

    private val curvePath = Path()
    private val ghostPath = Path()
    private val pastPath = Path()
    private val measure = PathMeasure()

    /**
     * The panel's scale for a day: its low and high over at least 6°. Today's takes yesterday in too
     * (Ieri), so the two curves share one scale and a gap on screen is a gap in degrees.
     */
    private fun range(f: Forecast, d: Int): Pair<Double, Double> {
        val all = (f.dayTemps(d).asList() + (if (d == 0) yesterdayOf(f).asList() else emptyList())).filter { !it.isNaN() }
        var lo = all.minOrNull() ?: 0.0
        var hi = all.maxOrNull() ?: 1.0
        if (hi - lo < 6) { val m = (hi + lo) / 2; lo = m - 3; hi = m + 3 }
        return lo to hi
    }

    private fun toFractions(t: DoubleArray, lo: Double, hi: Double): FloatArray {
        if (t.isEmpty()) return FloatArray(24) { 0.5f }
        return FloatArray(24) { i -> val v = t.getOrElse(i) { t.last() }; if (v.isNaN()) 0.5f else ((v - lo) / (hi - lo)).toFloat() }
    }

    /** The day's temperature as y fractions (0 low, 1 high) on the day's scale. */
    private fun fractions(f: Forecast, d: Int): FloatArray =
        range(f, d).let { (lo, hi) -> toFractions(f.dayTemps(d), lo, hi) }

    /** Yesterday on today's scale, or null when there is no yesterday to show. */
    private fun ghostFractions(f: Forecast): FloatArray? {
        val y = yesterdayOf(f)
        if (y.count { !it.isNaN() } < 12) return null
        return range(f, 0).let { (lo, hi) -> toFractions(y, lo, hi) }
    }

    /** A smooth line through the hours (Catmull-Rom as cubic Béziers). */
    private fun smooth(path: Path, xs: FloatArray, ys: FloatArray) {
        path.reset()
        path.moveTo(xs[0], ys[0])
        for (i in 0 until 23) {
            val x0 = xs[maxOf(i - 1, 0)]; val y0 = ys[maxOf(i - 1, 0)]
            val x3 = xs[minOf(i + 2, 23)]; val y3 = ys[minOf(i + 2, 23)]
            val c1x = xs[i] + (xs[i + 1] - x0) / 6f; val c1y = ys[i] + (ys[i + 1] - y0) / 6f
            val c2x = xs[i + 1] - (x3 - xs[i]) / 6f; val c2y = ys[i + 1] - (y3 - ys[i]) / 6f
            path.cubicTo(c1x, c1y, c2x, c2y, xs[i + 1], ys[i + 1])
        }
    }

    private fun currentFractions(f: Forecast): FloatArray {
        val to = fractions(f, day)
        val from = fromFrac ?: return to
        val m = morph?.value ?: 1f
        return FloatArray(24) { from[it] + (to[it] - from[it]) * m }
    }

    /**
     * Light standing on the axis: even across the hours, soft at both sides, gone at its height.
     * Made once in a unit box (-1 to 1 across, -1 to 0 up) and drawn scaled to each gap.
     */
    private val pool = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        fun ch(a: Float) = alpha(Palette.CHAMPAGNE, a)
        val up = LinearGradient(0f, 0f, 0f, -1f, intArrayOf(ch(1f), ch(0.5f), ch(0.16f), ch(0f)), floatArrayOf(0f, 0.3f, 0.65f, 1f), Shader.TileMode.CLAMP)
        val across = LinearGradient(-1f, 0f, 1f, 0f, intArrayOf(ch(0f), ch(0.5f), ch(1f), ch(1f), ch(0.5f), ch(0f)),
            floatArrayOf(0f, 0.14f, 0.3f, 0.7f, 0.86f, 1f), Shader.TileMode.CLAMP)
        shader = ComposeShader(up, across, PorterDuff.Mode.DST_IN)
    }

    /** A lit stretch of one day's axis: its ends in pixels, its hours, and how far it has come up. */
    private class Lit(val x0: Float, val x1: Float, val hours: IntRange, val a: Float)

    /** The gap's hours on the day shown, and on today while it fades to or from tomorrow. */
    private fun litFor(g: Schiarita.Gap?, r: RectF, xs: FloatArray, reveal: Float, ea: Float): List<Lit> {
        if (g == null) return emptyList()
        val out = ArrayList<Lit>(2)
        fun add(d: Int, a: Float) {
            val on = g.on(d) ?: return
            val x0 = xs[min(23, on.first)]
            // It comes up behind the line as the line draws over those hours
            val x1 = min(xs[min(23, on.last)], r.left + r.width() * reveal)
            if (a > 0.005f && x1 - x0 > 2 * dp) out += Lit(x0, x1, on, a * ea)
        }
        add(0, ghost.x.coerceIn(0f, 1f))
        if (day == 1) add(1, 1f - ghost.x.coerceIn(0f, 1f))
        return out
    }

    /** Schiarita: the sky opening over the dry hours, a low pool of light standing on the axis. */
    private fun drawPool(c: Canvas, l: Lit, axisY: Float) {
        val cx = (l.x0 + l.x1) / 2; val half = (l.x1 - l.x0) / 2
        val save = c.save()
        c.translate(cx, axisY)
        c.scale(half + 5 * dp, (52 + 14 * bask.x) * dp)
        pool.alpha = (255 * l.a * (0.24f + 0.12f * bask.x)).roundToInt().coerceIn(0, 255)
        c.drawRect(-1f, -1f, 1f, 0f, pool)
        c.restoreToCount(save)
    }

    /** The dry hours themselves, glowing along the axis; those already gone are fainter, as the line is. */
    private fun drawLit(c: Canvas, l: Lit, axisY: Float, nowX: Float) {
        fun glow(a: Float, b: Float, s: Float) {
            if (b - a < 0.5f * dp) return
            line.strokeWidth = 8f * dp; line.color = alpha(Palette.CHAMPAGNE, 0.06f * s); c.drawLine(a, axisY, b, axisY, line)
            line.strokeWidth = 6f * dp; line.color = alpha(Palette.CHAMPAGNE, 0.09f * s); c.drawLine(a, axisY, b, axisY, line)
            line.strokeWidth = 4.2f * dp; line.color = alpha(Palette.CHAMPAGNE, 0.16f * s); c.drawLine(a, axisY, b, axisY, line)
            line.strokeWidth = 2.4f * dp; line.color = alpha(Palette.CHAMPAGNE, s); c.drawLine(a, axisY, b, axisY, line)
        }
        val cut = nowX.coerceIn(l.x0, l.x1)
        if (cut > l.x0) {
            line.strokeWidth = 2.4f * dp; line.color = alpha(Palette.CHAMPAGNE, 0.4f * l.a)
            c.drawLine(l.x0, axisY, cut, axisY, line)
        }
        glow(cut, l.x1, l.a)
        line.strokeWidth = 1f * dp
    }

    /** How far the bead at [h] draws back from the light: most beside it, nothing a few hours off. */
    private fun drawnBack(h: Int, lit: List<Lit>): Float {
        var s = 0f
        for (l in lit) {
            if (h >= l.hours.last) s += 3.6f * dp * l.a * exp(-(h - l.hours.last) / 1.6f)
            else if (h < l.hours.first) s -= 3.6f * dp * l.a * exp(-(l.hours.first - 1 - h) / 1.6f)
        }
        return s
    }

    private fun drawCurve(c: Canvas, L: Lay, p: Place, f: Forecast, current: Boolean, ea: Float, k: Float) {
        val r = L.plot
        // Label: which day, and the way back to today when another day is shown
        ink.label.color = alpha(Palette.MUTED, ea * (0.25f + 0.75f * k))
        val title = if (day == 0) "TODAY" else Weather.dayName(f.dDate[day], day, short = false).uppercase(Locale.UK)
        c.drawText(title, r.left, L.curve.top + capHeight(ink.label), ink.label)
        if (day != 0 && current) {
            ink.meta.color = alpha(Palette.CHAMPAGNE, ea)
            val s = "Back to today"
            c.drawText(s, r.right - ink.meta.measureText(s), L.curve.top + capHeight(ink.meta), ink.meta)
        }

        // Fluido: today's lead shapes the day panel; another day is shown plain
        val lead = if (day == 0) leadOf(f) else Today.Lead.PLAIN
        val fr = currentFractions(f)
        // The low is written 18 dp under the line and the axis runs 6 dp under the plot: from 20 dp up, its
        // figures always end 8 dp clear of the axis, wherever the low falls (25 Dec 2026: the axis struck it through)
        val top = r.top + 34 * dp; val bottom = r.bottom - (if (L.flex) 24 else 20) * dp
        val xs = FloatArray(24) { r.left + r.width() * it / 23f }
        val ys = FloatArray(24) { bottom - (bottom - top) * fr[it] }
        // The climax: the line draws through the day and the sun seats at now
        val e = entrance
        val reveal = if (e != null && current && !regather) e.at(120f * ornament, 620f) else 1f
        // Aria, rain: the line draws with weight, sagging like a wet line between its ends, and
        // lifts into place once it has drawn through (snow is lighter)
        val wet = if (airArrive && current) air?.rain ?: 0f else 0f
        if (wet > 0f) {
            if (reveal >= 0.98f) weight.to(0f)
            val sag = 7 * dp * wet * weight.x * (if (air?.snow == true) 0.45f else 1f)
            for (i in 0 until 24) ys[i] += sag * sin(PI.toFloat() * i / 23f)
        }
        // The membrane yields under a finger: a soft lift that falls off either side
        if (current && bump.x > 0.001f && scrubX >= 0) {
            val sigma = 30 * dp
            for (i in 0 until 24) {
                val d = (xs[i] - scrubX) / sigma
                ys[i] -= 7 * dp * bump.x * exp(-d * d).toFloat()
            }
        }
        smooth(curvePath, xs, ys)

        // Schiarita: the light stands behind both lines
        val axisY = r.bottom + 6 * dp
        val lit = litFor(gapOf(p, f), r, xs, reveal, ea)
        lit.forEach { drawPool(c, it, axisY) }

        // Ieri: yesterday, already there before today draws over it. A stipple, not a line: the
        // trace of a day that has gone, on today's own scale, and left unbent by the finger
        val gA = ghost.x * ea * (0.35f + 0.65f * k)
        val gfr = if (gA > 0.005f) ghostFractions(f) else null
        val gys = gfr?.let { g -> FloatArray(24) { bottom - (bottom - top) * g[it] } }
        if (gys != null) {
            smooth(ghostPath, xs, gys)
            measure.setPath(ghostPath, false)
            val gl = measure.length
            val step = 4.2f * dp
            val pos = FloatArray(2)
            fill.color = alpha(Palette.IVORY, 0.36f * gA)
            var dist = 0f
            while (dist <= gl) { measure.getPosTan(dist, pos, null); c.drawCircle(pos[0], pos[1], 0.9f * dp, fill); dist += step }
        }

        measure.setPath(curvePath, false)
        val len = measure.length
        pastPath.reset()
        val nowH = if (day == 0) (f.now % 24) else -1
        val nowFrac = if (nowH >= 0) nowH / 23f else 0f
        // Past hours faint, the rest full
        line.strokeWidth = 1.7f * dp
        if (nowH > 0) {
            measure.getSegment(0f, len * min(nowFrac, reveal), pastPath, true)
            line.color = alpha(Palette.IVORY, 0.32f * ea); c.drawPath(pastPath, line)
            pastPath.reset()
        }
        if (reveal > nowFrac || nowH <= 0) {
            measure.getSegment(len * (if (nowH > 0) nowFrac else 0f), len * reveal, pastPath, true)
            // On a rain-led day the temperature steps back so the rain can lead
            line.color = alpha(Palette.IVORY, (if (lead == Today.Lead.RAIN) 0.62f else 0.94f) * ea); c.drawPath(pastPath, line)
        }

        // Axis: a hairline, brighter between sunrise and sunset
        line.strokeWidth = 1f * dp; line.color = alpha(Palette.IVORY, 0.14f * ea)
        c.drawLine(r.left, axisY, r.right, axisY, line)
        val rise = f.minutes(f.dRise.getOrElse(day) { "" }); val set = f.minutes(f.dSet.getOrElse(day) { "" })
        val riseX = r.left + r.width() * (rise / 60f) / 23f
        val setX = r.left + r.width() * min(23f, set / 60f) / 23f
        val lightLed = lead == Today.Lead.LIGHT && rise in 0 until set
        if (rise in 0 until set) {
            // A light-led day lights its daylight fully, a little heavier
            line.color = alpha(Palette.CHAMPAGNE, (if (lightLed) 0.95f else 0.5f) * ea)
            if (lightLed) line.strokeWidth = 2f * dp
            c.drawLine(riseX, axisY, setX, axisY, line)
            line.strokeWidth = 1f * dp
        }
        val nowX = if (nowH >= 0) xs[nowH] + (xs[min(23, nowH + 1)] - xs[nowH]) * (minutesNow(f) / 60f) else r.left
        lit.forEach { drawLit(c, it, axisY, nowX) }
        // Light-led: sunrise and sunset written where they fall, in place of the nearby anchors
        val lightMarks = if (lightLed && !(current && scrubX >= 0)) listOf(riseX to Today.clockOf(rise), setX to Today.clockOf(set)) else emptyList()
        lightMarks.forEach { (x, s) ->
            ink.meta.color = alpha(Palette.CHAMPAGNE, ea * (0.3f + 0.7f * k))
            val tw = ink.meta.measureText(s)
            c.drawText(s, (x - tw / 2).coerceIn(r.left, r.right - tw), axisY + 18 * dp, ink.meta)
        }
        // Hour anchors, fading near a scrubbing finger
        ink.meta.color = Palette.MUTED
        for (h in intArrayOf(0, 6, 12, 18, 23)) {
            val x = xs[h]
            if (lightMarks.any { abs(it.first - x) < 34 * dp }) continue
            val near = if (current && scrubX >= 0) (abs(x - scrubX) / (40 * dp)).coerceIn(0f, 1f) else 1f
            ink.meta.color = alpha(Palette.MUTED, ea * near * (0.3f + 0.7f * k))
            val s = if (h == 23) "23" else "%02d".format(h)
            val tw = ink.meta.measureText(s)
            val tx = when (h) { 0 -> x; 23 -> x - tw; else -> x - tw / 2 }
            c.drawText(s, tx, axisY + 18 * dp, ink.meta)
        }
        // Rain: one bead per hour, as full as its chance, only where there is a chance
        val falling = wet > 0f && e != null
        val snow = air?.snow == true
        for (h in 0 until 24) {
            val idx = day * 24 + h
            val pr = f.hRain.getOrElse(idx) { 0 }
            if (pr < 10) continue
            // A rain-led day: the beads lead, fuller and larger
            val big = if (lead == Today.Lead.RAIN) 1.6f else 1f
            val a0 = ea * (min(1f, (0.2f + 0.8f * pr / 100f) * (if (big > 1f) 1.25f else 1f))) * (0.4f + 0.6f * k)
            val rad = (1.6f + 1.4f * pr / 100f) * big * dp
            // Schiarita: the rain on either side draws back to make room for the light
            val hx = (xs[h] + drawnBack(h, lit)).coerceIn(r.left, r.right)
            var bx = hx; var by = axisY + 34 * dp; var ba = a0
            if (falling && e != null) {
                // Aria: each bead drops onto the axis as the line passes over its hour, falling as
                // rain falls (accelerating), or as snow (slower, swaying); a downpour's lands with a ring
                if (beadAt[h] < 0f && reveal >= h / 23f) beadAt[h] = e.reached(h / 23f, 120f * ornament, 620f)
                if (beadAt[h] < 0f) continue
                val fallMs = if (snow) 520f else 260f
                val p = ((e.elapsed - beadAt[h]) / fallMs).coerceIn(0f, 1f)
                val drop = 18 * dp * (0.6f + 0.4f * wet)
                by -= drop * (if (snow) (1f - p) else (1f - p * p))
                if (snow) bx += 2.2f * dp * sin(p * 2f * PI.toFloat()) * (1f - p)
                ba = a0 * min(1f, p * 3f)
                val land = (e.elapsed - beadAt[h] - fallMs) / 240f
                if (!snow && wet > 0.5f && land in 0f..1f) {
                    line.strokeWidth = 0.8f * dp
                    line.color = alpha(Palette.ACQUA, a0 * 0.7f * (1f - land) * (wet - 0.5f) * 2f)
                    c.drawCircle(hx, axisY + 34 * dp, rad + 7 * dp * land, line)
                }
            }
            fill.color = alpha(Palette.ACQUA, ba)
            c.drawCircle(bx, by, rad, fill)
        }
        // High and low marked where they happen
        if (!(current && scrubHour >= 0)) {
            val t = f.dayTemps(day)
            if (t.isNotEmpty()) {
                val hiI = t.indices.maxByOrNull { t[it] } ?: 0; val loI = t.indices.minByOrNull { t[it] } ?: 0
                ink.meta.color = alpha(Palette.MUTED, ea * reveal * (0.3f + 0.7f * k))
                fun mark(i: Int, above: Boolean) {
                    val s = units.t(t[i]); val tw = ink.meta.measureText(s)
                    val x = (xs[i] - tw / 2).coerceIn(r.left, r.right - tw)
                    c.drawText(s, x, if (above) ys[i] - 9 * dp else ys[i] + 18 * dp, ink.meta)
                }
                mark(hiI, true); if (loI != hiI) mark(loI, false)
            }
        }
        // Ieri: the trace names itself once, on its far side from today, on the flattest stretch
        // where it stands well apart, clear of the dots under its whole width and of the marks
        if (gys != null && !(current && scrubHour >= 0)) {
            val label = "yesterday"; val tw = ink.meta.measureText(label); val cap = capHeight(ink.meta)
            val t = f.dayTemps(day)
            val keep = mutableListOf<RectF>()
            if (t.isNotEmpty()) {
                val hiI = t.indices.maxByOrNull { t[it] } ?: 0; val loI = t.indices.minByOrNull { t[it] } ?: 0
                keep += RectF(xs[hiI] - 22 * dp, ys[hiI] - 9 * dp - cap - 4 * dp, xs[hiI] + 22 * dp, ys[hiI] - 5 * dp)
                keep += RectF(xs[loI] - 22 * dp, ys[loI] + 14 * dp - cap, xs[loI] + 22 * dp, ys[loI] + 22 * dp)
            }
            if (nowH >= 0) keep += RectF(xs[nowH] - 16 * dp, ys[nowH] - 16 * dp, xs[min(23, nowH + 1)] + 16 * dp, ys[nowH] + 16 * dp)
            val stepX = xs[1] - xs[0]
            var best: Pair<RectF, Float>? = null
            for (h in 1..22) {
                val sep = abs(gys[h] - ys[h])
                if (sep < 18 * dp) continue
                val above = gys[h] < ys[h]
                val x0 = (xs[h] - tw / 2).coerceIn(r.left, r.right - tw)
                val hl = ((x0 - xs[0]) / stepX).toInt().coerceIn(0, 23)
                val hr = ((x0 + tw - xs[0]) / stepX).toInt().coerceIn(0, 23) + 1
                val span = (hl..min(23, hr)).map { gys[it] }
                val base = if (above) span.minOrNull()!! - 7 * dp else span.maxOrNull()!! + 7 * dp + cap
                if (base - cap < r.top + 4 * dp || base > r.bottom) continue
                val box = RectF(x0, base - cap, x0 + tw, base)
                // Never across today's line either
                if ((hl..min(23, hr)).any { ys[it] in box.top - 3 * dp..box.bottom + 3 * dp }) continue
                if (keep.any { RectF.intersects(it, box) }) continue
                val score = sep - 1.5f * ((span.maxOrNull() ?: 0f) - (span.minOrNull() ?: 0f))
                if (best == null || score > best.second) best = box to score
            }
            best?.first?.let { box ->
                ink.meta.color = alpha(Palette.MUTED, 0.85f * gA * reveal)
                c.drawText(label, box.left, box.bottom, ink.meta)
            }
        }
        // Now: the sun seated on the line (the climax); at night, the moon in its real phase
        if (nowH >= 0 && !(current && scrubHour >= 0)) {
            val mark = if (current) air else null
            if (!sunKicked && reveal >= nowFrac) {
                sunKicked = true; sun.snap(0f); sun.to(1f)
                if (entrance != null && hapticsOn) { if (ariaOn) Aria.seat(this, mark) else tick(HapticFeedbackConstants.CONFIRM) }
            }
            val s = if (sunKicked) sun.x else 0f
            if (s > 0.001f) {
                val cx = xs[nowH] + (xs[min(23, nowH + 1)] - xs[nowH]) * (minutesNow(f) / 60f)
                val cy = yAt(xs, ys, cx)
                // Cloud veils it: the glow opens only as far as the cover allows (Aria)
                val veil = if (ariaOn) mark?.veil ?: 0f else 0f
                if (mark?.night == true && day == 0) drawMoon(c, cx, cy, s, ea, veil)
                else {
                    fill.color = alpha(Palette.CHAMPAGNE, 0.18f * ea * ornament * (1f - 0.7f * veil))
                    c.drawCircle(cx, cy, 11 * dp * s * (1f - 0.3f * veil), fill)
                    // Under cloud the disc itself pales, and a soft haze of cloud lies across it
                    fill.color = alpha(Palette.CHAMPAGNE, ea * (1f - 0.35f * veil)); c.drawCircle(cx, cy, 5 * dp * s, fill)
                    if (veil > 0.3f) {
                        val v = (veil - 0.3f) / 0.7f
                        fill.color = alpha(Palette.IVORY, 0.10f * ea * v); c.drawCircle(cx, cy, 8.5f * dp * s, fill)
                        fill.color = alpha(Palette.IVORY, 0.14f * ea * v); c.drawCircle(cx, cy, 6.2f * dp * s, fill)
                    }
                }
            }
        }
        // Scrub: the hour under the finger
        if (current && scrubHour >= 0) {
            val cx = xs[scrubHour]; val cy = ys[scrubHour]
            line.strokeWidth = 1f * dp; line.color = alpha(Palette.CHAMPAGNE, 0.45f * bump.x)
            c.drawLine(cx, cy + 8 * dp, cx, axisY, line)
            fill.color = Palette.CHAMPAGNE; c.drawCircle(cx, cy, 5 * dp, fill)
            val idx = day * 24 + scrubHour
            val plain = "${f.hourOf(idx)}  ${units.t(f.hTemp.getOrElse(idx) { Double.NaN })}"
            // Ieri: on today, the same hour yesterday rides along when there is room
            val was = if (day == 0) yesterdayOf(f).getOrNull(scrubHour)?.takeIf { !it.isNaN() } else null
            val s = was?.let { "$plain  ·  yesterday ${units.t(it)}" }?.takeIf { ink.primary.measureText(it) <= r.width() } ?: plain
            val tw = ink.primary.measureText(s)
            ink.primary.color = Palette.IVORY
            c.drawText(s, (cx - tw / 2).coerceIn(r.left, r.right - tw), r.top + 14 * dp, ink.primary)
        }
    }

    private fun minutesNow(f: Forecast) = (f.minutes(f.nowTime) % 60).toFloat()

    /** The moon's colour: ivory cooled a quarter of the way toward Cielo's rain blue. */
    private val moonInk = mix(Palette.IVORY, Palette.ACQUA, 0.25f)

    /**
     * The moon seated on the line: its lit share and the way its lit side faces, from the Kit's
     * ephemeris for the place, so tonight's crescent or gibbous is the one outside. The dark part
     * shows faintly, as earthshine does; cloud dims the halo as it does the sun's glow.
     */
    private fun drawMoon(c: Canvas, cx: Float, cy: Float, s: Float, ea: Float, veil: Float) {
        val p = places.getOrNull(page) ?: return
        val key = "${p.id}|${System.currentTimeMillis() / 600_000}"
        if (key != moonKey) {
            moonKey = key
            runCatching { com.cerniera.kit.Sky.moonAt(com.cerniera.kit.Sky.Place(p.name, p.lat, p.lon)) }.getOrNull()?.let { m ->
                moonLit = m.illumination; moonLimb = m.brightLimb
            }
        }
        val r = 5.4f * dp * s
        fill.color = alpha(moonInk, 0.12f * ea * ornament * (0.3f + 0.7f * moonLit.toFloat()) * (1f - 0.7f * veil))
        c.drawCircle(cx, cy, 12 * dp * s * (1f - 0.3f * veil), fill)
        fill.color = alpha(moonInk, 0.16f * ea); c.drawCircle(cx, cy, r, fill)
        // The lit part, drawn with its bright side to the right, then turned to face the sun
        val k = moonLit.toFloat().coerceIn(0f, 1f)
        val term = r * abs(1f - 2f * k)
        moonPath.reset()
        moonPath.addArc(RectF(-r, -r, r, r), -90f, 180f)                      // the lit half, right side
        if (k < 0.5f) moonPath.arcTo(RectF(-term, -r, term, r), 90f, -180f)   // crescent: the terminator bows right
        else moonPath.arcTo(RectF(-term, -r, term, r), 90f, 180f)             // gibbous: it bows left
        moonPath.close()
        val save = c.save()
        c.translate(cx, cy); c.rotate((moonLimb - 90.0).toFloat())
        fill.color = alpha(moonInk, ea); c.drawPath(moonPath, fill)
        c.restoreToCount(save)
    }

    private fun yAt(xs: FloatArray, ys: FloatArray, x: Float): Float {
        val i = (((x - xs[0]) / (xs[23] - xs[0])) * 23).toInt().coerceIn(0, 22)
        val t = ((x - xs[i]) / (xs[i + 1] - xs[i])).coerceIn(0f, 1f)
        return ys[i] + (ys[i + 1] - ys[i]) * t
    }

    private fun drawRow(c: Canvas, r: RectF, f: Forecast, n: Int, chosen: Boolean, wMin: Double, wMax: Double, ea: Float, k: Float) {
        line.strokeWidth = 1f * dp; line.color = alpha(Palette.IVORY, 0.08f * ea)
        if (n > 0) c.drawLine(r.left, r.top, r.right, r.top, line)
        val cy = r.centerY()
        val name = Weather.dayName(f.dDate[n], n)
        ink.primary.color = alpha(if (chosen) Palette.CHAMPAGNE else Palette.IVORY, ea)
        c.drawText(name, r.left, cy + capHeight(ink.primary) / 2, ink.primary)
        val gx = r.left + 72 * dp
        Glyphs.draw(c, Weather.describe(f.dCode.getOrElse(n) { 3 }).second, true, gx, cy, 26 * dp, dp, ea)
        val rain = f.dRain.getOrElse(n) { 0 }
        if (rain >= 20) {
            ink.meta.color = alpha(Palette.ACQUA, ea * (0.4f + 0.6f * k))
            c.drawText("$rain%", gx + 22 * dp, cy + capHeight(ink.meta) / 2, ink.meta)
        }
        val hiS = units.t(f.dMax.getOrElse(n) { Double.NaN }); val loS = units.t(f.dMin.getOrElse(n) { Double.NaN })
        val hiW = 34 * dp
        val tR = r.right - hiW - 8 * dp
        val tL = max(r.left + 178 * dp, r.left + r.width() * 0.52f)
        ink.figures.color = alpha(Palette.IVORY, ea)
        c.drawText(hiS, r.right - ink.figures.measureText(hiS), cy + capHeight(ink.figures) / 2, ink.figures)
        ink.figures.color = alpha(Palette.MUTED, ea)
        c.drawText(loS, tL - 10 * dp - ink.figures.measureText(loS), cy + capHeight(ink.figures) / 2, ink.figures)
        // The range on the week's scale
        val span = (wMax - wMin).coerceAtLeast(1.0)
        fun x(t: Double) = tL + (tR - tL) * ((t - wMin) / span).toFloat()
        line.strokeWidth = 4 * dp; line.color = alpha(Palette.IVORY, 0.07f * ea)
        c.drawLine(tL, cy, tR, cy, line)
        line.color = alpha(if (chosen) Palette.CHAMPAGNE else Palette.IVORY, (if (chosen) 1f else 0.5f) * ea)
        val a = x(f.dMin.getOrElse(n) { wMin }); val b = x(f.dMax.getOrElse(n) { wMax })
        c.drawLine(a, cy, max(b, a + 0.5f * dp), cy, line)
        if (n == 0) {
            // Now, on today's range
            val nx = x(f.temp).coerceIn(a, max(a, b))
            fill.color = Palette.GROUND; c.drawCircle(nx, cy, 4.5f * dp, fill)
            fill.color = alpha(Palette.IVORY, ea); c.drawCircle(nx, cy, 3f * dp, fill)
        }
    }

    /**
     * The longest of [forms] that fits [room]. None fitting is a fault, never a look: the last is cut
     * with an ellipsis and, in debug builds, written to cuts.txt so the launch test fails on it
     * (21 Dec 2026: "Wettest 16..." and "Hum...y..." reached the phone).
     */
    private val cuts = LinkedHashSet<String>()
    private fun pick(forms: List<String>, p: Paint, room: Float, kind: Tile? = null): String {
        forms.firstOrNull { p.measureText(it) <= room + 0.5f }?.let { return it }
        val last = forms.last()
        if (kind != null && debuggable && cuts.add("$kind:$last")) runCatching { java.io.File(context.filesDir, "cuts.txt").writeText(cuts.joinToString("\n")) }
        return fit(last, p as TextPaint, room)
    }

    /** One tile's words and instrument for day [d]: readings on today, the forecast on any other day. */
    private fun drawTile(c: Canvas, kind: Tile, r: RectF, f: Forecast, d: Int, ea: Float, k: Float) {
        // Narrow (the two at the foot of the glance on the turned cover): tighter margins, every line
        // in its short form, and an instrument only where it stands clear of the words
        val narrow = r.width() < 130 * dp
        val padX = (if (narrow) 14 else 16) * dp
        val labels: List<String>    // longest first, like the small print
        val value: String
        val sub: List<String>       // longest first: the first that fits on a line is drawn
        val ix = r.right - 30 * dp; val iy = r.top + 30 * dp
        fun DoubleArray.on(): Double? = getOrNull(d)?.takeIf { !it.isNaN() }
        when (kind) {
            Tile.WIND -> {
                val v = if (d == 0) f.wind else f.dWind.on()
                val dir = if (d == 0) f.windDir else f.dDir.on()?.roundToInt()
                val gust = (if (d == 0) f.gusts else f.dGust.on())?.takeIf { it >= (v ?: 0.0) + 8 }?.let { units.w(it).substringBefore(' ') }
                labels = if (d == 0) listOf("WIND") else listOf("WIND UP TO", "WIND"); value = v?.let { units.w(it) } ?: "–"
                val label = pick(labels, ink.label, r.width() - 2 * padX)
                sub = Giorno.wind(dir, gust) + listOfNotNull(gust?.let { "Gusts $it" }, dir?.let { Weather.compass(it) })
                // The needle points where the wind is going; level with the figure where the label needs the room
                val clear = padX + ink.label.measureText(label) + 6 * dp <= ix - 13 * dp - r.left
                val room = padX + ink.tile.measureText(value) + 6 * dp <= ix - 13 * dp - r.left
                if ((clear || room) && !narrow) dir?.let { Glyphs.needle(c, ix, if (clear) iy else r.top + 52 * dp + capHeight(ink.tile) / 2, 13 * dp, (it + 180f) % 360f, dp, ea) }
            }
            Tile.SUN -> {
                val rise = f.dRise.getOrElse(d) { "" }; val set = f.dSet.getOrElse(d) { "" }
                val t = if (d == 0) f.daylight() else 0f
                val up = d == 0 && t in 0f..1f
                labels = listOf(if (up) "SUNSET" else "SUNRISE"); val label = labels[0]
                value = if (up) set.drop(11).take(5) else (if (t > 1f) f.dRise.getOrElse(1) { rise } else rise).drop(11).take(5)
                val mins = f.minutes(set) - f.minutes(rise)
                sub = if (d > 0) listOf("Sunset " + set.drop(11).take(5))
                    else if (mins > 0) "${mins / 60} h ${"%02d".format(mins % 60)} m".let { listOf("$it of daylight", "$it of light", "$it light") } else listOf("")
                val tight = padX + ink.label.measureText(label) + 6 * dp > ix - 17 * dp - r.left
                if (!tight || !narrow) Glyphs.sunArc(c, if (tight) ix + 5 * dp else ix, iy + 7 * dp, (if (tight) 11 else 13) * dp, t, dp, ea)
            }
            Tile.FEELS -> {
                labels = listOf("FEELS LIKE", "FEELS")
                val label = pick(labels, ink.label, r.width() - 2 * padX)
                if (d == 0) {
                    value = units.t(f.feels ?: f.temp)
                    sub = f.humidity?.let { listOf("Humidity $it%", "$it% humidity", "$it% humid") } ?: listOf("")
                    // Three to a row, the label runs under the ring: there it sits level with the figure
                    // instead, and only where the figure leaves it clear room (21 Dec: it ran into "2°")
                    val clear = padX + ink.label.measureText(label) + 6 * dp <= ix - 13 * dp - r.left
                    val room = padX + ink.tile.measureText(value) + 8 * dp <= ix - 13 * dp - r.left
                    val ry = if (clear) iy else r.top + 52 * dp + capHeight(ink.tile) / 2
                    if (clear || room) f.humidity?.let { Glyphs.ring(c, ix, ry, 12 * dp, it / 100f, Palette.ACQUA, dp, ea) }
                } else {
                    value = units.t(f.dFeelsMax.on() ?: Double.NaN)
                    sub = f.dFeelsMin.on()?.let { listOf("As low as ${units.t(it)}", "Low ${units.t(it)}") } ?: listOf("")
                }
            }
            Tile.RAIN -> {
                val (v, w) = Giorno.rain(f, d)
                labels = (if (d == 0) listOf("RAIN TODAY") else if (v.endsWith("%")) listOf("RAIN CHANCE") else emptyList()) + "RAIN"; value = v; sub = w
            }
            Tile.UV -> {
                val uv = f.dUv.on() ?: 0.0
                labels = if (d == 0) listOf("UV TODAY", "UV") else listOf("UV"); value = uv.roundToInt().toString()
                sub = listOf(when { uv < 6 -> "Moderate"; uv < 8 -> "High"; uv < 11 -> "Very high"; else -> "Extreme" })
                val label = pick(labels, ink.label, r.width() - 2 * padX)
                if (padX + ink.label.measureText(label) + 6 * dp <= ix - 13 * dp - r.left)
                    Glyphs.ring(c, ix, iy, 12 * dp, (uv / 11).toFloat(), Palette.CHAMPAGNE, dp, ea)
            }
            Tile.AIR -> {
                val q = Giorno.air(f, d)
                labels = listOf("AIR QUALITY", "AIR"); value = q.toString()
                sub = when { q <= 60 -> listOf("Moderate"); q <= 80 -> listOf("Poor"); q <= 100 -> listOf("Very poor"); else -> listOf("Extremely poor", "Hazardous") }
            }
            Tile.VIS -> {
                val v = f.visibility ?: 0.0
                // In a word, as the widget has it. In fog the distance stays beneath: 900 m and 100 m are
                // both very poor, and nothing alike on the road
                labels = listOf("VISIBILITY"); value = com.cerniera.kit.WeatherCard.sight(v)
                sub = if (v < 1000) "${v.roundToInt()} m".let { listOf("Fog · $it", it) } else listOf("Mist")
            }
        }
        // As TalkBack reads it: always the fullest wording, whatever fits on the glass
        spoken["$d$kind"] = listOf(labels.first().lowercase(Locale.UK).replaceFirstChar { it.uppercase() }.replace("Uv", "UV"), value, sub.first()).filter { it.isNotBlank() }.joinToString(", ")
        ink.label.color = alpha(Palette.MUTED, ea * (0.25f + 0.75f * k))
        c.drawText(pick(labels, ink.label, r.width() - 2 * padX, kind), r.left + padX, r.top + 18 * dp + capHeight(ink.label), ink.label)
        ink.tile.color = alpha(Palette.IVORY, ea)
        // A narrow tile (two at the foot of the glance): where the figure and its unit don't fit at
        // full size, the unit steps down to the small print on the same line, as a maker would set
        // it ("4.3 mm" read "4.3..." on 21 Dec), so the figure is never cut
        val vy = r.top + 52 * dp + capHeight(ink.tile); val vRoom = r.width() - 2 * padX
        val sp = value.lastIndexOf(' ')
        if (kind == Tile.VIS) {   // words, not a figure and its unit: where they don't fit, both step down together
            val full = ink.tile.textSize
            ink.tile.textSize = full * min(1f, vRoom / ink.tile.measureText(value))
            c.drawText(value, r.left + padX, vy, ink.tile)
            ink.tile.textSize = full
        } else if (ink.tile.measureText(value) > vRoom && sp > 0) {
            val num = value.substring(0, sp); val unit = value.substring(sp + 1)
            val nw = ink.tile.measureText(num)
            c.drawText(num, r.left + padX, vy, ink.tile)
            ink.meta.color = alpha(Palette.MUTED, ea * (0.4f + 0.6f * k))
            c.drawText(pick(listOf(unit), ink.meta, vRoom - nw - 4 * dp, kind), r.left + padX + nw + 4 * dp, vy, ink.meta)
        } else c.drawText(pick(listOf(value), ink.tile, vRoom, kind), r.left + padX, vy, ink.tile)
        ink.meta.color = alpha(Palette.MUTED, ea * (0.4f + 0.6f * k))
        val room = r.width() - padX - 10 * dp
        val words = pick(sub, ink.meta, room, kind)
        c.drawText(words, r.left + padX, r.top + 88 * dp + capHeight(ink.meta), ink.meta)
    }

    private fun refreshing() = places.isNotEmpty() && (places[page].id in busy || (locating && places[page].here))

    private fun drawPull(c: Canvas) {
        val x = pull.x
        if (x < 0.5f) { drawRefreshing(c); return }
        val L = layFor(page)
        val share = (x / threshold()).coerceIn(0f, 1f)
        val cx = (L.aL + L.aR) / 2; val half = (L.aR - L.aL) / 2 * share
        line.strokeWidth = 1.2f * dp
        line.color = if (share >= 1f) Palette.CHAMPAGNE else alpha(Palette.IVORY, 0.4f)
        val y = topInset + 4 * dp
        c.drawLine(cx - half, y, cx + half, y, line)
    }

    /**
     * While the forecast is on its way, the same hairline carries a short bead of light back and
     * forth, slow and faint, so a pull is seen to have been heard. It goes as soon as the data lands.
     */
    private fun drawRefreshing(c: Canvas) {
        if (!refreshing()) return
        val L = layFor(page)
        val l = L.aL; val r = L.aR; val span = r - l
        val t = (SystemClock.uptimeMillis() % 1800L) / 1800f
        val p = 0.5f - 0.5f * kotlin.math.cos(t * 2 * Math.PI.toFloat())   // eased there and back
        val seg = span * 0.18f
        val cx = l + seg / 2 + (span - seg) * p
        val y = topInset + 4 * dp
        line.strokeWidth = 1.2f * dp
        line.color = alpha(Palette.IVORY, 0.12f)
        c.drawLine(l, y, r, y, line)
        line.color = alpha(Palette.CHAMPAGNE, 0.85f)
        c.drawLine(cx - seg / 2, y, cx + seg / 2, y, line)
    }

    private fun threshold() = 76 * dp

    private val clock = SimpleDateFormat("HH:mm", Locale.UK)

    private fun statusStamp(p: Place, f: Forecast?): String = when {
        locating && p.here -> "Finding you"
        p.id in busy -> "Updating"
        f == null -> ""
        else -> {
            val age = System.currentTimeMillis() - f.fetched
            when {
                age < 2 * 60_000 -> "Just now"
                age < 3 * 3_600_000 -> "Updated " + clock.format(Date(f.fetched))
                age < 48 * 3_600_000 -> "Updated ${age / 3_600_000} h ago"
                else -> "Updated ${age / 86_400_000} days ago"
            } + if (p.id in failed) " · offline" else ""
        }
    }

    private fun statusLine(p: Place?, failedNow: Boolean): String =
        if (failedNow) "No forecast yet. Check the connection, then pull down to try again." else "Fetching the forecast"

    // ---- touch ----
    private enum class Mode { NONE, SCRUB, VERTICAL, HORIZONTAL }
    private var mode = Mode.NONE
    private var maybeScrub = false
    private var x0 = 0f; private var y0 = 0f; private var lastY = 0f
    private var vt: VelocityTracker? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private fun contentY(y: Float, L: Lay) = y + scroll - pull.x * (1f - 0.5f * ((y + scroll) / L.height).coerceIn(0f, 1f))

    private fun feelSpeed(dpPerMs: Float) {
        if (!concentratoOn) { calm.to(1f); return }
        // Concentrato: above walking pace, labels and secondary text step back
        val s = ((dpPerMs / dp - 0.6f) / (1.8f - 0.6f)).coerceIn(0f, 1f)
        calm.to(1f - 0.75f * s)
    }

    private fun tick(kind: Int = HapticFeedbackConstants.CLOCK_TICK) { if (hapticsOn) performHapticFeedback(kind) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (places.isEmpty()) return false
        val L = layFor(page)
        val f = forecastOf(places[page])
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                x0 = e.x; y0 = e.y; lastY = e.y
                scroller.forceFinished(true)
                mode = Mode.NONE
                val cy = contentY(e.y, L)
                maybeScrub = f != null && cy >= L.plot.top - 10 * dp && cy <= L.plot.bottom + 40 * dp && e.x >= L.plot.left - 12 * dp && e.x <= L.plot.right + 12 * dp
                if (maybeScrub && f != null) startScrub(e.x, L)
                pressed = L.rows.indexOfFirst { it.contains(e.x, cy) }
                if (pressed >= 0) { press.to(1f) }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - x0; val dy = e.y - y0
                if (mode == Mode.NONE && (abs(dx) > slop || abs(dy) > slop)) {
                    mode = when {
                        maybeScrub && abs(dx) >= abs(dy) -> Mode.SCRUB
                        abs(dy) > abs(dx) -> Mode.VERTICAL
                        else -> Mode.HORIZONTAL
                    }
                    if (mode != Mode.SCRUB) endScrub()
                    press.to(0f)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    lastY = e.y
                }
                when (mode) {
                    Mode.SCRUB -> {
                        moveScrub(e.x, L)
                        movedAt = SystemClock.uptimeMillis()
                        vt?.computeCurrentVelocity(1); feelSpeed(abs(vt?.xVelocity ?: 0f))
                    }
                    Mode.VERTICAL -> {
                        val d = lastY - e.y; lastY = e.y
                        if (scroll <= 0f && (d < 0 || pullRaw > 0)) {
                            pullRaw = (pullRaw - d).coerceAtLeast(0f)
                            val lim = 150 * dp
                            pull.snap(lim * (1f - exp(-pullRaw / lim)))
                            val nowArmed = pull.x >= threshold()
                            if (nowArmed != armed) { armed = nowArmed; if (armed) onArmed() }
                        } else {
                            scroll = (scroll + d).coerceIn(0f, maxScroll())
                            vt?.computeCurrentVelocity(1); feelSpeed(abs(vt?.yVelocity ?: 0f))
                        }
                    }
                    Mode.HORIZONTAL -> {
                        val atEdge = (dx > 0 && page == 0) || (dx < 0 && page == places.size - 1)
                        // At the first or last place the membrane gives a little, then holds
                        pageX.snap(if (atEdge) 60 * dp * (1f - exp(-abs(dx) / (180 * dp))) * Math.signum(dx) else dx)
                        vt?.computeCurrentVelocity(1); feelSpeed(abs(vt?.xVelocity ?: 0f))
                        dotsUntil = SystemClock.uptimeMillis() + 1600
                    }
                    Mode.NONE -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f; val vy = vt?.yVelocity ?: 0f
                press.to(0f)
                when (mode) {
                    Mode.SCRUB -> endScrub()
                    Mode.VERTICAL -> {
                        if (pullRaw > 0f) {
                            if (pull.x >= threshold() && e.actionMasked == MotionEvent.ACTION_UP) onRefresh(places[page])
                            pullRaw = 0f; armed = false; pull.to(0f)
                        } else {
                            scroller.fling(0, scroll.roundToInt(), 0, (-vy).roundToInt(), 0, 0, 0, maxScroll().roundToInt(), 0, (40 * dp).roundToInt())
                        }
                    }
                    Mode.HORIZONTAL -> {
                        val w = width.toFloat()
                        val dx = pageX.x
                        val go = when {
                            (dx < -w * 0.22f || vx < -700 * dp) && page < places.size - 1 -> 1
                            (dx > w * 0.22f || vx > 700 * dp) && page > 0 -> -1
                            else -> 0
                        }
                        if (go != 0) {
                            page += go
                            pageX.snap(dx + go * w)
                            day = 0; morph = null; fromFrac = null
                            scroll = scroll.coerceAtMost(maxScroll())
                            onPage(page); describe()
                        }
                        pageX.to(0f)
                        dotsUntil = SystemClock.uptimeMillis() + 1600
                    }
                    Mode.NONE -> {
                        endScrub()
                        if (e.actionMasked == MotionEvent.ACTION_UP) tap(e.x, contentY(e.y, L), L, f)
                    }
                }
                mode = Mode.NONE
                vt?.recycle(); vt = null
                invalidate()
            }
        }
        return true
    }

    private fun startScrub(x: Float, L: Lay) {
        bump.to(1f)
        moveScrub(x, L)
    }

    private fun moveScrub(x: Float, L: Lay) {
        scrubX = x.coerceIn(L.plot.left, L.plot.right)
        val h = (((scrubX - L.plot.left) / L.plot.width()) * 23f).roundToInt().coerceIn(0, 23)
        if (h != scrubHour) {
            // Schiarita: the light has edges you can feel, a soft detent going in and coming out
            val on = places.getOrNull(page)?.let { gapOf(it, forecastOf(it)) }?.on(day)
            fun inside(x: Int) = on != null && x >= on.first && x < on.last
            if (scrubHour >= 0) { if (inside(h) != inside(scrubHour)) { if (hapticsOn) Detent.soft(this) } else tick() }
            scrubHour = h
            bask.to(if (inside(h)) 1f else 0f)
        }
    }

    private fun endScrub() {
        if (scrubHour < 0 && bump.target == 0f) return
        bump.to(0f); bask.to(0f); scrubHour = -1
        postDelayed({ if (scrubHour < 0) { scrubX = -1f; invalidate() } }, 260)
    }

    /**
     * A drawn control's touch area: never shorter than 48 dp, grown evenly above and below so the
     * drawing itself stays exactly where it is.
     */
    private fun hit(r: RectF): RectF = RectF(r).apply { val need = 48 * dp - height(); if (need > 0f) inset(0f, -need / 2f) }

    /** How far along the header the place's name can be tapped. */
    private fun nameEnd(L: Lay) = L.header.left + (if (L.flex) L.aR - L.aL else L.header.width()) * 0.7f

    /** "Back to today", at the end of the curve's own line. */
    private fun todayBtn(L: Lay) = RectF(max(L.plot.left, L.plot.right - 140 * dp), L.curve.top - 16 * dp, L.plot.right + 12 * dp, L.curve.top + 32 * dp)

    private fun tap(x: Float, y: Float, L: Lay, f: Forecast?) {
        if (hit(L.header).contains(x, y) && x < nameEnd(L)) { onPlaces(); return }
        val footY = y - footShift(L, f)
        if (hit(L.placesBtn).contains(x, footY)) { onPlaces(); return }
        if (hit(L.settingsBtn).contains(x, footY)) { onSettings(); return }
        if (f == null) return
        // Only over the words themselves: side by side, a day of the week can sit level with them
        if (day != 0 && todayBtn(L).contains(x, y)) { chooseDay(0, f); return }
        val row = L.rows.indexOfFirst { it.contains(x, y) }
        if (row >= 0) chooseDay(if (row == day) 0 else row, f)
    }

    private fun chooseDay(d: Int, f: Forecast) {
        if (d == day) return
        fromFrac = currentFractions(f)
        fromDay = day
        day = d
        if (debuggable) runCatching { java.io.File(context.filesDir, "day.txt").writeText("$d ${landingShows()} ${tilesFor(f, d).joinToString(",")}") }
        morph = Tween(420f)
        tick()
        describe(); invalidate()
    }

    /** Spoken summary, and what the launch test reads. */
    private fun describe() {
        if (places.isEmpty()) return
        val p = places[page]; val f = forecastOf(p)
        contentDescription = if (f == null) "${p.name}. ${statusLine(p, p.id in failed)}"
        else "${p.name}, ${units.t(f.temp)}, ${Weather.describe(f.code, f.isDay).first}. ${Weather.verdict(f)}. " +
            (gapOf(p, f)?.let { Schiarita.lines(f, it).first() + ". " } ?: "") +
            (approdo?.takeIf { landsOn(page) }?.let { t ->
                Approdo.lines(t.placeName, Approdo.dayWord(t.start, System.currentTimeMillis()), Approdo.clock(t.start), units.t(t.temp),
                    Weather.describe(t.code, t.isDay).first, t.rain).first() + ". "
            } ?: "") + (ieriOf(f)?.let { Ieri.lines(it, units.fahrenheit).first() + ". " } ?: "") +
            (evenings[p.id]?.let { Indomani.lines(it, units).first() + ". " } ?: "") + Weather.weekLine(f)
        a11yChanged()
    }

    // ---- TalkBack: the drawn controls as real, separately focusable items ----
    // The page is one drawn view, so TalkBack could only read the summary above. These virtual nodes
    // give it the place (opens Places), the way back to today, each day of the week, each tile's reading,
    // Places and Settings, where they sit on the glass now; a double-tap does what a tap does. The page
    // itself scrolls for TalkBack, so what sits below the fold is reached as any list is.

    private val a11y by lazy { context.getSystemService(AccessibilityManager::class.java) }
    private var a11yFocused = NONE_ID
    private var a11yHovered = NONE_ID

    private fun a11yIds(): List<Int> {
        if (places.isEmpty()) return emptyList()
        val f = forecastOf(places[page])
        val L = layFor(page)
        val days = if (f == null) 0 else min(L.rows.size, f.days)
        return listOfNotNull(ID_HEADER, ID_TODAY.takeIf { day != 0 && f != null }) + (0 until days).map { ID_DAY + it } +
            (if (f == null) emptyList() else tilesOn(L, f, day).indices.map { ID_TILE + it }) + ID_PLACES + ID_SETTINGS
    }

    private fun isDay(id: Int) = id in ID_DAY until ID_TILE
    private fun isTile(id: Int) = id >= ID_TILE
    /** What each tile says, by day and kind, kept as it is drawn. */
    private val spoken = HashMap<String, String>()

    /** Scrolls the page by [by] px for TalkBack, at once: false where there is nothing more that way. */
    private fun a11yScroll(by: Float): Boolean {
        val to = (scroll + by).coerceIn(0f, maxScroll())
        if (abs(to - scroll) < 1f) return false
        scroller.forceFinished(true); scroll = to
        invalidate()
        if (a11y?.isEnabled == true) {
            val e = AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED)
            e.packageName = context.packageName; e.className = "android.widget.ScrollView"
            e.isScrollable = true; e.scrollY = scroll.toInt(); e.maxScrollY = maxScroll().toInt()
            e.setSource(this)
            parent?.requestSendAccessibilityEvent(this, e)
        }
        a11yChanged()
        return true
    }

    /** Brings an item wholly into view when TalkBack lands on it. */
    private fun a11yShow(id: Int): Boolean {
        val b = a11yBounds(id) ?: return false
        val low = b.bottom - (height - bottomInset); val high = b.top - topInset
        return if (low > 0) a11yScroll(low + 12 * dp) else if (high < 0) a11yScroll(high - 12 * dp) else false
    }

    /** Where a virtual item is now, in this view's coordinates (at rest: the pull is ignored). */
    private fun a11yBounds(id: Int): RectF? {
        if (places.isEmpty()) return null
        val L = layFor(page); val f = forecastOf(places[page])
        val r = when {
            id == ID_HEADER -> RectF(L.header.left, L.header.top, nameEnd(L), L.header.bottom)
            id == ID_PLACES -> RectF(L.placesBtn).apply { offset(0f, footShift(L, f)) }
            id == ID_SETTINGS -> RectF(L.settingsBtn).apply { offset(0f, footShift(L, f)) }
            id == ID_TODAY -> todayBtn(L)
            isTile(id) -> f?.let { tilesOn(L, it, day).getOrNull(id - ID_TILE)?.second }?.let { RectF(it) } ?: return null
            isDay(id) -> L.rows.getOrNull(id - ID_DAY)?.let { RectF(it) } ?: return null
            else -> return null
        }
        return hit(r).apply { offset(0f, -scroll) }
    }

    private fun a11yLabel(id: Int): String {
        val p = places.getOrNull(page) ?: return ""
        return when {
            id == ID_HEADER -> "${p.name}. Places"
            id == ID_PLACES -> "Places"
            id == ID_SETTINGS -> "Settings"
            id == ID_TODAY -> "Back to today"
            isTile(id) -> forecastOf(p)?.let { f -> tilesOn(layFor(page), f, day).getOrNull(id - ID_TILE)?.let { spoken["$day${it.first}"] } } ?: ""
            else -> {
                val f = forecastOf(p) ?: return ""
                val d = id - ID_DAY
                val name = Weather.dayName(f.dDate.getOrElse(d) { "" }, d, short = false)
                val sky = Weather.describe(f.dCode.getOrElse(d) { f.code }).first
                val hi = f.dMax.getOrNull(d)?.let { "high ${units.t(it)}" }
                val lo = f.dMin.getOrNull(d)?.let { "low ${units.t(it)}" }
                val rain = f.dRain.getOrNull(d)?.takeIf { it > 0 }?.let { "$it% chance of rain" }
                listOfNotNull(name, sky, hi, lo, rain).joinToString(", ")
            }
        }
    }

    private fun a11yClick(id: Int): Boolean {
        val f = places.getOrNull(page)?.let { forecastOf(it) }
        when {
            id == ID_HEADER || id == ID_PLACES -> onPlaces()
            id == ID_SETTINGS -> onSettings()
            id == ID_TODAY && f != null -> chooseDay(0, f)
            isDay(id) && f != null -> { val d = id - ID_DAY; chooseDay(if (d == day) 0 else d, f) }
            else -> return false
        }
        a11yEvent(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
        return true
    }

    private fun classOf(id: Int) = if (isTile(id)) "android.widget.TextView" else if (isDay(id)) "android.widget.RadioButton" else "android.widget.Button"

    private fun a11yEvent(id: Int, type: Int) {
        if (a11y?.isEnabled != true || parent == null) return
        val e = AccessibilityEvent(type)
        e.packageName = context.packageName
        e.className = classOf(id)
        e.text.add(a11yLabel(id))
        e.setSource(this, id)
        parent.requestSendAccessibilityEvent(this, e)
    }

    private fun a11yChanged() {
        if (a11y?.isEnabled != true || parent == null) return
        val e = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        e.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        e.setSource(this)
        parent.requestSendAccessibilityEvent(this, e)
    }

    private val a11yProvider = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            if (id == HOST_VIEW_ID) {
                val info = AccessibilityNodeInfo(this@SkyView)
                onInitializeAccessibilityNodeInfo(info)
                a11yIds().forEach { info.addChild(this@SkyView, it) }
                val most = maxScroll()
                if (most > 1f) {
                    info.className = "android.widget.ScrollView"
                    info.isScrollable = true
                    if (scroll < most - 1f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                    if (scroll > 1f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                }
                return info
            }
            val b = a11yBounds(id) ?: return null
            val info = AccessibilityNodeInfo(this@SkyView, id)
            info.setParent(this@SkyView)
            info.packageName = context.packageName
            info.className = classOf(id)
            info.contentDescription = a11yLabel(id)
            val loc = IntArray(2).also { getLocationOnScreen(it) }
            val screen = Rect(b.left.toInt() + loc[0], b.top.toInt() + loc[1], b.right.toInt() + loc[0], b.bottom.toInt() + loc[1])
            info.setBoundsInScreen(screen)
            info.isVisibleToUser = b.bottom > 0f && b.top < height
            info.isEnabled = true
            info.isClickable = !isTile(id)
            info.isScreenReaderFocusable = true
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN)
            if (isDay(id)) {
                info.isCheckable = true
                info.isChecked = id - ID_DAY == day
                info.stateDescription = if (id - ID_DAY == day) "Showing" else null
            }
            if (!isTile(id)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            if (a11yFocused == id) {
                info.isAccessibilityFocused = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
            } else info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            return info
        }

        override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
            if (id == HOST_VIEW_ID) return when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> a11yScroll((height - topInset - bottomInset) * 0.8f)
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> a11yScroll(-(height - topInset - bottomInset) * 0.8f)
                else -> performAccessibilityAction(action, args)
            }
            if (action == android.R.id.accessibilityActionShowOnScreen) return a11yShow(id)
            return when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> a11yClick(id)
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (a11yFocused == id) return false
                    val was = a11yFocused
                    a11yFocused = id
                    a11yShow(id)
                    if (was != NONE_ID) a11yEvent(was, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    a11yEvent(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (a11yFocused != id) return false
                    a11yFocused = NONE_ID
                    a11yEvent(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    true
                }
                else -> false
            }
        }
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = a11yProvider

    /** Explore by touch: the item under the finger is announced as it moves. */
    override fun dispatchHoverEvent(e: MotionEvent): Boolean {
        if (a11y?.isTouchExplorationEnabled != true) return super.dispatchHoverEvent(e)
        val at = when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_EXIT -> NONE_ID
            else -> a11yIds().firstOrNull { a11yBounds(it)?.contains(e.x, e.y) == true } ?: NONE_ID
        }
        if (at != a11yHovered) {
            if (a11yHovered != NONE_ID) a11yEvent(a11yHovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            a11yHovered = at
            if (at != NONE_ID) a11yEvent(at, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
        return at != NONE_ID || super.dispatchHoverEvent(e)
    }

    @Suppress("unused")
    private fun dist(a: Float, b: Float) = sqrt(a * a + b * b)

    companion object {
        // Virtual ids for TalkBack's items; days follow on from ID_DAY
        private const val NONE_ID = Int.MIN_VALUE
        private const val ID_HEADER = 1
        private const val ID_PLACES = 2
        private const val ID_SETTINGS = 3
        private const val ID_TODAY = 4
        private const val ID_DAY = 100
        private const val ID_TILE = 200
        /** The glance's own words, in dp. */
        const val SAY = 19f
        /** Approdo's line under the glance, in dp. */
        const val APPRODO_H = 22f
        /** Ieri's line under the glance, in dp. */
        const val IERI_H = 22f
        /** Indomani's line under the glance, in dp. */
        const val INDOMANI_H = 22f
        /** A line's mark and the space after it, in dp. */
        const val MARK = 23f
    }
}
