package com.fergusonconsultancy.cielo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Esordio (22 Dec 2026): a debut. Mechack: "The first time Cielo opens on a phone with no places,
 * it asks where to look, 'Where I am' or a search, over an empty sky, and takes °C or °F and mph or
 * km/h from the phone's region. Nobody but you starts in Leeds."
 *
 * The rules live here, free of Android, so they are tested on the JVM; the screen is [EsordioView].
 */
object Esordio {
    /** Where the weather is given in Fahrenheit: the US, its territories, and the few that share its habit. */
    private val FAHRENHEIT = setOf("US", "PR", "GU", "VI", "AS", "MP", "UM", "BS", "BZ", "KY", "PW", "FM", "MH")

    /** Where speed is given in miles an hour: the UK and its islands, the US, and those that follow either. */
    private val MILES = setOf("GB", "IM", "JE", "GG", "US", "PR", "GU", "VI", "AS", "MP", "UM", "AG", "AI", "BS", "BZ",
        "DM", "FK", "GD", "KN", "KY", "LC", "LR", "MS", "SH", "TC", "VC", "VG", "WS", "PW", "FM", "MH")

    /** The phone's own temperature choice (Regional preferences, Android 14 and later) wins over its region. */
    fun fahrenheit(l: Locale): Boolean = when (l.getUnicodeLocaleType("mu")) {
        "fahrenhe" -> true
        "celsius" -> false
        else -> l.country.uppercase(Locale.ROOT) in FAHRENHEIT
    }

    /** "mph" or "kmh". A phone with no region gets km/h, as most of the world does. */
    fun wind(l: Locale): String = if (l.country.uppercase(Locale.ROOT) in MILES) "mph" else "kmh"

    /** The phone's region, as it formats things. */
    fun phone(): Locale = Locale.getDefault(Locale.Category.FORMAT)

    const val MARK = "esordio"

    /**
     * What a Cielo installed before Esordio is still owed. Leeds, °C and mph were never written down
     * then, only assumed, so a phone already using them would lose them on updating. Anything kept at
     * all means Cielo has been used here: those three are written as they stood. A new phone is owed nothing.
     */
    fun owed(kept: Set<String>): Set<String> =
        if (kept.isEmpty() || MARK in kept) emptySet() else setOf("places", "fahrenheit", "wind") - kept
}

/** Whoever asked for "where I am": the Places sheet, or Esordio. */
interface Asker {
    val closing: Boolean
    /** A line under the field, and optionally one action beneath it; an empty line clears both. */
    fun say(s: String, actionLabel: String? = null, onAction: (() -> Unit)? = null)
    /** The fix is being looked for. */
    fun finding() {}
    /** The places changed. */
    fun render()
}

/**
 * Cielo with nowhere to look yet. The sky is empty but it is still Cielo's sky: the one light, where
 * the phone's clock puts the sun, over the day's line with no day on it, level from edge to edge,
 * and an open ring at now where the sun will seat. Beneath, the question and its two answers.
 *
 * At rest the words stand at the foot of the glass, under the thumb. While a town is typed they rise
 * to the top so the results have the room, and the line gives way. One column on the cover; two
 * either side of the crease wherever Cielo itself uses two, the question left and the answers right.
 */
@SuppressLint("ViewConstructor")
class EsordioView(
    context: Context,
    search: (String, (List<Place>?) -> Unit) -> Unit,
    private val pick: (Place) -> Unit,
    private val locate: () -> Unit,
    /** The place just chosen, once there is one. */
    private val chosen: () -> Place?,
) : FrameLayout(context), Asker {

    private val dp = resources.displayMetrics.density
    private fun px(v: Float) = (v * dp).toInt()

    override var closing = false
        private set
    /** A place has been given and its forecast is on the way: nothing more is asked. */
    var opening = false
        private set

    private val towns = TownSearch(context, "Search for a town or city", "Choose", search) { p -> if (!opening) pick(p) }
    private val question = Bits.run { context.words(QUESTION_TWO, 44f, Palette.IVORY).apply {
        typeface = Type.display(context); setLineSpacing(0f, 1.04f); isAccessibilityHeading = true
    } }
    private val under = Bits.run { context.words("One place to begin with. You can add more later.", 15f, Palette.MUTED, 450).apply {
        setPadding(0, px(12f), 0, 0); setLineSpacing(0f, 1.25f)
    } }
    private val units = Bits.run { context.words("", 12.5f, Palette.MUTED, 500).apply {
        setPadding(0, px(18f), 0, 0); setLineSpacing(0f, 1.25f)
    } }
    private val here = whereIAm()
    private val asking = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val answers = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    // Words on their way from one place to another are never trimmed at an edge they pass
    private val pair = LinearLayout(context).apply { clipChildren = false; clipToPadding = false }
    private val stage = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false }

    private var insetL = 0; private var insetT = 0; private var insetR = 0; private var insetB = 0
    private var keyboard = 0
    /** The keyboard's last word on its height, not yet believed. */
    private var said = 0
    private val keyboardGone = Runnable { keyboard = said; arrange() }

    private val still = Aria.animationsOff(context)
    private var born: Tween? = null
    private var working = false
    private var workFrom = 0L

    // ---- debug builds only: where things are, for the launch test ----
    private val recorder = Runnable {
        if (!BuildConfig.DEBUG) return@Runnable
        fun box(v: View): String {
            if (!v.isShown) return "null"
            val at = IntArray(2); v.getLocationInWindow(at)
            return "[${at[0]},${at[1]},${at[0] + v.width},${at[1] + v.height}]"
        }
        val open = wordsTop() - insetT >= 128 * dp
        runCatching {
            java.io.File(context.filesDir, "esordio.json").writeText("{\"question\":${box(question)},\"here\":${box(here)}," +
                "\"field\":${box(towns.field)},\"units\":${box(units)},\"note\":${box(towns.note)},\"results\":${towns.results.childCount},\"first\":${towns.results.getChildAt(0)?.let { box(it) } ?: "null"}," +
                "\"says\":\"${units.text}\",\"line\":${if (open) lineY().toInt() else -1}," +
                "\"width\":$width,\"height\":$height,\"top\":$insetT,\"foot\":${maxOf(insetB, keyboard)},\"density\":$dp}")
        }
    }

    init {
        setWillNotDraw(false)
        setBackgroundColor(Palette.GROUND)
        isClickable = true
        // Reached by a physical keyboard, the page itself is never the thing in focus: Android would lay
        // its grey highlight over the whole sky. The two answers still show theirs
        isFocusable = false; defaultFocusHighlightEnabled = false
        scroll.isFocusable = false; scroll.defaultFocusHighlightEnabled = false
        towns.field.id = R.id.esordio_field
        // The turned cover is short: the field stays in Cielo, never the keyboard's own full-screen one
        towns.field.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        towns.field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) { arrange() }
        })
        // The one screen where the prompt has to be read, so it is a step brighter than in Places
        towns.field.setHintTextColor(Palette.MUTED)
        towns.note.setLineSpacing(0f, 1.2f)
        towns.note.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        asking.addView(question)
        asking.addView(under)
        answers.addView(here, LinearLayout.LayoutParams(-1, -2))
        answers.addView(towns.field, LinearLayout.LayoutParams(-1, px(60f)).apply { topMargin = px(10f) })
        answers.addView(towns.note)
        answers.addView(towns.noteAction, LinearLayout.LayoutParams(-2, -2))
        answers.addView(towns.results)
        answers.addView(units)
        pair.addView(asking); pair.addView(answers)
        stage.addView(pair, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(stage, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(-1, -1))
        showUnits()
        // Whenever the words move (a keyboard, a note, the results), they travel there on the family's
        // one curve, and the sky above them follows. A turn or a fold is a new page: they are just there.
        pair.addOnLayoutChangeListener { _, l, t, r, _, ol, ot, or, ob ->
            if (ob > 0 && t != ot && r - l == or - ol && !still) {
                pair.translationY += (ot - t).toFloat()
                pair.animate().translationY(0f).setDuration(380).setInterpolator(Tween.EASE).setUpdateListener { invalidate() }.start()
            } else if (r - l != or - ol) { pair.animate().cancel(); pair.translationY = 0f }
            invalidate()
            record()
        }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> invalidate() }
        rise(asking, 60L); rise(answers, 140L)
        born = if (still) null else Tween(620f)
    }

    private fun rise(v: View, after: Long) {
        if (still) return
        v.alpha = 0f; v.translationY = 14 * dp
        v.animate().alpha(1f).translationY(0f).setStartDelay(after).setDuration(420).setInterpolator(Tween.EASE).start()
    }

    /** "Where I am": the same open ring as the one waiting on the line, with the phone at its centre. */
    private fun whereIAm(): View = with(Bits) {
        val c = context
        val r = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Bits.round(Palette.RAISED, c.dp(16f)); clipToOutline = true // the focus highlight keeps the corners
            minimumHeight = px(72f)
            setPadding(px(18f), px(14f), px(18f), px(14f))
            contentDescription = "Where I am. Uses your approximate location, and follows you"
            setOnClickListener { if (!opening) { hideKeyboard(); locate() } }
        }
        val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        t.addView(c.words("Where I am", 16f, Palette.CHAMPAGNE, 600))
        t.addView(c.words("Uses your approximate location, and follows you", 12.5f, Palette.MUTED, 500).apply {
            setPadding(0, px(5f), px(12f), 0); setLineSpacing(0f, 1.2f)
        })
        r.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(object : View(c) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.CHAMPAGNE }
            override fun onDraw(k: Canvas) {
                val x = width / 2f; val y = height / 2f
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f * dp; k.drawCircle(x, y, 9 * dp, p)
                p.style = Paint.Style.FILL; k.drawCircle(x, y, 3 * dp, p)
            }
        }, LinearLayout.LayoutParams(px(24f), px(24f)))
        r
    }

    private fun showUnits() = with(Store) {
        val t = if (context.fahrenheit) "°F" else "°C"
        val w = when (context.windUnit) { "kmh" -> "km/h"; "ms" -> "m/s"; else -> "mph" }
        units.text = "$t and $w, from your phone's region. Change in Settings."
    }

    // ---- the four shapes ----
    /** The bars and the keyboard, all in pixels from the window's edges. */
    fun place(l: Int, t: Int, r: Int, b: Int, ime: Int) {
        if (BuildConfig.DEBUG) android.util.Log.d("Esordio", "bars $l,$t,$r,$b keyboard $ime in ${width}x$height, words at ${pair.top}+${pair.translationY}")
        insetL = l; insetT = t; insetR = r; insetB = b
        // Android 13 on a large screen can say the keyboard has gone and is back several times a second
        // while it never moves (seen on the emulator, 22 Dec). With the field still being typed in, the
        // words wait to be sure before they come down
        removeCallbacks(keyboardGone)
        if (ime < keyboard && towns.field.hasFocus()) { said = ime; postDelayed(keyboardGone, 350) } else keyboard = ime
        arrange()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        // Not from inside this layout pass: the views it changes are being laid out by it
        post { arrange() }
    }

    private fun arrange() {
        if (width == 0 || height == 0) return
        // The same line Cielo's sky draws between one column and two
        val wide = width >= 600 * dp
        val pad = px(if (wide) 28f else 22f)
        val foot = maxOf(insetB, keyboard)
        val room = height - insetT - foot
        val searching = !opening && (keyboard > insetB || towns.field.text.isNotEmpty())
        val short = room < 440 * dp

        stage.setPadding(insetL + pad, insetT + px(if (searching || short) 16f else 24f), insetR + pad, foot + px(if (short) 16f else 28f))
        stage.gravity = if (searching) Gravity.TOP else Gravity.BOTTOM

        pair.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (wide) {
            // Either side of the crease, which is the middle of the glass, not of what the cut-out leaves
            val gap = (pad * 0.8f).toInt()
            asking.layoutParams = LinearLayout.LayoutParams((width / 2 - insetL - pad - gap).coerceAtLeast(1), -2)
            answers.layoutParams = LinearLayout.LayoutParams((width / 2 - insetR - pad - gap).coerceAtLeast(1), -2).apply { leftMargin = 2 * gap }
        } else {
            asking.layoutParams = LinearLayout.LayoutParams(-1, -2)
            answers.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(26f) }
        }
        question.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (short) 38f else 44f)

        // Broken where it reads well, never leaving "look?" alone; the turned cover has room for one line
        question.text = if (wide && short && !(searching && room >= 300 * dp)) QUESTION else QUESTION_TWO

        // With a keyboard on a short glass, only the field and what it finds. In two columns the towns
        // take the question's place beside the field, since the keyboard leaves no room beneath it
        val tight = searching && room < 300 * dp
        val beside = tight && wide
        question.visibility = if (beside) GONE else VISIBLE
        under.visibility = if (beside) GONE else VISIBLE
        val home = if (beside) asking else answers
        if (towns.results.parent !== home) {
            (towns.results.parent as? LinearLayout)?.removeView(towns.results)
            if (beside) asking.addView(towns.results) else answers.addView(towns.results, answers.indexOfChild(units))
        }
        asking.visibility = if (tight && !wide) GONE else VISIBLE
        here.visibility = if (tight) GONE else VISIBLE
        (towns.field.layoutParams as LinearLayout.LayoutParams).topMargin = if (tight) 0 else px(10f)
        units.visibility = if (searching) GONE else VISIBLE
        requestLayout(); invalidate()
        record()
    }

    private fun record() { if (BuildConfig.DEBUG) { removeCallbacks(recorder); postDelayed(recorder, 500) } }

    // ---- the empty sky ----
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * The light with no place to read it from: the phone's clock and time zone say how high the sun
     * roughly stands, and how far through its day it is.
     */
    private fun light(): Light {
        val now = System.currentTimeMillis()
        val lon = TimeZone.getDefault().rawOffset / 3_600_000.0 * 15.0
        val l = Light.of(Place("", "", "", 0.0, lon), null, now)
        return Light(((dayShare() * 24f - 6f) / 12f).coerceIn(0.08f, 0.92f), l.strength, l.reach, l.colour)
    }

    /** How much of the phone's day has gone, 0 to 1. */
    private fun dayShare(): Float = Calendar.getInstance().let { (it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE)) / 1440f }

    /** Where the words begin, in this view's own pixels, as they are being shown now. */
    private fun wordsTop() = pair.top + pair.translationY - scroll.scrollY

    private fun lineY() = insetT + (wordsTop() - insetT) * 0.58f

    // PROBE, to be taken out
    override fun requestLayout() { android.util.Log.d("EsordioAsk", android.util.Log.getStackTraceString(Throwable()).lines().drop(2).take(9).joinToString("<") { it.trim().removePrefix("at ").substringBefore("(") }); super.requestLayout() }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { android.util.Log.d("EsordioLaid", "$ch"); super.onLayout(ch, l, t, r, b) }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        android.util.Log.d("EsordioDrew", "born ${born != null} working $working")
        val b = born
        val e = b?.at(0f, 620f) ?: 1f
        light().draw(c, 0f, width.toFloat(), height.toFloat(), 0.6f + 0.4f * e)

        // The line gives way as the words rise, and is gone before they could touch it
        val open = ((wordsTop() - insetT - 72 * dp) / (56 * dp)).coerceIn(0f, 1f)
        if (open > 0f) {
            val pad = (if (width >= 600 * dp) 28 else 22) * dp
            val l = insetL + pad; val r = width - insetR - pad
            val y = lineY(); val ring = 8 * dp
            val x = l + ring + (r - l - 2 * ring) * dayShare()
            // Drawn outwards from now, as the day's own line will be drawn through it
            stroke.strokeWidth = 1.4f * dp
            stroke.color = alpha(Palette.CHAMPAGNE, 0.42f * open)
            if (x - ring > l) c.drawLine(x - ring - (x - ring - l) * e, y, x - ring, y, stroke)
            if (x + ring < r) c.drawLine(x + ring, y, x + ring + (r - x - ring) * e, y, stroke)
            stroke.color = alpha(Palette.CHAMPAGNE, 0.95f * open * e)
            c.drawCircle(x, y, ring, stroke)
            // Looking: a point of light runs the line towards the ring, again and again until it's answered
            if (working) {
                fill.shader = null
                if (still) { fill.color = alpha(Palette.CHAMPAGNE, open); c.drawCircle(x, y, 3 * dp, fill) }
                else {
                    val t = ((android.os.SystemClock.uptimeMillis() - workFrom) % 1500L) / 1500f
                    val k = Tween.EASE.getInterpolation(t)
                    fill.color = alpha(Palette.CHAMPAGNE, open * minOf(1f, t * 6f) * minOf(1f, (1f - t) * 6f))
                    c.drawCircle(l + (x - l) * k, y, 3 * dp, fill)
                    if (x - l < 60 * dp || r - x > x - l) c.drawCircle(r + (x - r) * k, y, 3 * dp, fill)
                }
            }
        }
        if (b != null) { if (b.over(620f)) born = null else postInvalidateOnAnimation() }
        else if (working && open > 0f && !still) postInvalidateOnAnimation()
    }

    // ---- what it says ----
    override fun say(s: String, actionLabel: String?, onAction: (() -> Unit)?) {
        working = false
        towns.say(s, actionLabel, onAction)
        invalidate()
    }

    override fun finding() { working = true; workFrom = android.os.SystemClock.uptimeMillis(); invalidate() }

    /** A place was given: the words say so and the light keeps looking until its forecast lands. */
    override fun render() {
        val p = chosen() ?: return
        if (opening) return
        opening = true
        hideKeyboard()
        towns.clear()
        towns.field.isEnabled = false
        here.alpha = 0.5f; towns.field.alpha = 0.5f
        say(if (p.here && p.name == "Here") "Fetching the forecast" else "Fetching the forecast for ${p.name}")
        finding()
        arrange()
    }

    /** The first sky is ready: the question clears and the page beneath arrives through it. */
    fun leave(gone: () -> Unit) {
        if (closing) return
        closing = true
        hideKeyboard()
        animate().alpha(0f).setDuration(260).setInterpolator(Tween.EASE).withEndAction(gone).start()
    }

    /** Once it is leaving, a touch belongs to the sky beneath. */
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean = if (closing) false else super.dispatchTouchEvent(e)

    private fun hideKeyboard() {
        towns.field.clearFocus()
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onDetachedFromWindow() {
        towns.stop()
        removeCallbacks(recorder); removeCallbacks(keyboardGone)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val QUESTION = "Where should Cielo look?"
        const val QUESTION_TWO = "Where should\nCielo look?"
    }
}
