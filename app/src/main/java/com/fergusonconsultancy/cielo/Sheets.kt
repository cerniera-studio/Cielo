package com.fergusonconsultancy.cielo

import com.cerniera.kit.Tier
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Cielo's small helpers for real views: Jost words and labels. Controls come from the Kit. */
object Bits {
    fun Context.dp(v: Float) = v * resources.displayMetrics.density

    fun Context.words(s: String, size: Float, colour: Int, weight: Int = 450, tracking: Float = 0f) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, size); setTextColor(colour)
        typeface = Type.sans(this@words, weight); letterSpacing = tracking
        includeFontPadding = false
    }

    fun Context.label(s: String) = words(s.uppercase(), 11f, Palette.MUTED, 600, 0.14f).apply {
        setPadding(0, dp(26f).toInt(), 0, dp(10f).toInt())
    }

    fun round(colour: Int, r: Float) = GradientDrawable().apply { setColor(colour); cornerRadius = r }

    /** A place as a row: its name, a line beneath, and one word at the edge that acts on it. */
    fun Context.placeRow(title: String, detail: String, action: String?, chosen: Boolean = false, onAction: (() -> Unit)? = null, onTap: (() -> Unit)? = null): View {
        val c = this
        val r = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(60f).toInt()
        }
        val text = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        text.addView(c.words(title, 15.5f, if (chosen) Palette.CHAMPAGNE else Palette.IVORY, 600))
        if (detail.isNotEmpty()) text.addView(c.words(detail, 12.5f, Palette.MUTED, 500).apply { setPadding(0, c.dp(4f).toInt(), 0, 0) })
        r.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        if (action != null) r.addView(c.words(action, 14f, if (onTap == null) Palette.CHAMPAGNE else Palette.MUTED, 600).apply {
            setPadding(c.dp(16f).toInt(), c.dp(14f).toInt(), 0, c.dp(14f).toInt()); minHeight = c.dp(48f).toInt(); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { (onAction ?: onTap)?.invoke() }
        })
        if (onTap != null) r.setOnClickListener { onTap() } else if (onAction != null) r.setOnClickListener { onAction() }
        return r
    }

    /** A name, a line on what it does, and the Kit's drawn switch, the same in every app. */
    fun Context.toggle(title: String, detail: String, on: Boolean, set: (Boolean) -> Unit): View {
        val c = this
        val r = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, c.dp(8f).toInt(), 0, c.dp(8f).toInt()) }
        val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        t.addView(c.words(title, 15.5f, Palette.IVORY, 600))
        t.addView(c.words(detail, 12.5f, Palette.MUTED, 500).apply { setPadding(0, c.dp(4f).toInt(), c.dp(12f).toInt(), 0); setLineSpacing(0f, 1.2f) })
        r.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        val s = com.cerniera.kit.Toggle(c, on) { v -> set(v) }.apply { contentDescription = title }
        r.addView(s)
        r.setOnClickListener { s.performClick() }
        return r
    }

    /** The Kit's segmented control: the champagne thumb stretches as it travels (the Membrane). */
    fun Context.segments(options: List<String>, chosen: Int, pick: (Int) -> Unit): View =
        com.cerniera.kit.Segmented(this, options, chosen, pick)
}

/**
 * A sheet that rises from the foot of the screen (on the main screen, the right half) on one
 * crisp deceleration, and leaves the same way. Tap outside it, press back, Done, or pull it down
 * (from the handle, the title, or the body when it is scrolled to the top) to close.
 */
@SuppressLint("ViewConstructor")
open class Sheet(context: Context, title: String) : FrameLayout(context) {
    private val scrim = View(context).apply { setBackgroundColor(0x99000000.toInt()); alpha = 0f }
    private lateinit var scroll: ScrollView
    protected val panel: FrameLayout = PullFrame(context, { y -> y < scroll.top || scroll.scrollY <= Bits.run { context.dp(6f) } }, { scrim.alpha = it }, { close() })
    protected val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    var onClosed: () -> Unit = {}
    var closing = false
        private set

    init {
        with(Bits) {
            addView(scrim, LayoutParams(-1, -1))
            scrim.setOnClickListener { close() }
            panel.background = GradientDrawable().apply {
                setColor(Palette.SURFACE)
                val r = context.dp(28f); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            panel.isClickable = true
            scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; isFillViewport = false }
            val pad = context.dp(24f).toInt()
            body.setPadding(pad, context.dp(TOP).toInt(), pad, pad)
            val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(context.words(title, 22f, Palette.IVORY, 600), LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(context.words("Done", 15f, Palette.CHAMPAGNE, 600).apply {
                setPadding(pad / 2, 0, 0, 0); minHeight = context.dp(48f).toInt(); minWidth = context.dp(48f).toInt()
                gravity = Gravity.CENTER_VERTICAL or Gravity.END; setOnClickListener { close() }
            })
            body.addView(head)
            scroll.addView(body)
            panel.addView(scroll, LayoutParams(-1, -2))
            // The handle: a hairline bar at the top that the pull and a tap both answer
            panel.addView(FrameLayout(context).apply {
                contentDescription = "Close"
                setOnClickListener { close() }
                addView(View(context).apply { background = GradientDrawable().apply { setColor(Palette.HAIRLINE); cornerRadius = context.dp(2f) } },
                    LayoutParams(context.dp(36f).toInt(), context.dp(4f).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = context.dp(9f).toInt() })
            }, LayoutParams(context.dp(96f).toInt(), context.dp(48f).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(panel, LayoutParams(-1, -2, Gravity.BOTTOM))
        }
    }

    private var wide = false
    private var edges = android.graphics.Insets.NONE

    /**
     * Where the sheet stands: its top never under the clock and the battery, and its words clear of the
     * camera's cutout and the navigation bar at either side ([edges], with the keyboard in the bottom).
     */
    fun place(wide: Boolean, edges: android.graphics.Insets) { this.wide = wide; this.edges = edges; settleIn() }

    /** Turned or resized while it is up: its width is half of the glass there is now, not of the one there was. */
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); post { settleIn() } }

    private fun settleIn() = with(Bits) {
        if (width == 0) return@with
        // Only when something differs: setting them lays the sheet out again, even to the same place
        val lp = panel.layoutParams as LayoutParams
        val across = if (wide) this@Sheet.width / 2 else -1; val top = edges.top + context.dp(8f).toInt()
        if (lp.width != across || lp.topMargin != top || lp.gravity != (Gravity.BOTTOM or Gravity.END)) {
            lp.width = across; lp.topMargin = top; lp.gravity = Gravity.BOTTOM or Gravity.END
            panel.layoutParams = lp
        }
        val pad = context.dp(24f).toInt()
        val l = pad + (if (wide) 0 else edges.left); val r = pad + edges.right; val b = pad + edges.bottom
        if (body.paddingLeft != l || body.paddingRight != r || body.paddingBottom != b) body.setPadding(l, body.paddingTop, r, b)
    }

    fun open() {
        panel.post {
            panel.translationY = panel.height.toFloat()
            panel.animate().translationY(0f).setDuration(380).setInterpolator(Tween.EASE).start()
            scrim.animate().alpha(1f).setDuration(300).start()
        }
    }

    fun close() {
        if (closing) return
        closing = true
        hideKeyboard()
        panel.animate().translationY(panel.height.toFloat()).setDuration(260).setInterpolator(Tween.EASE).withEndAction {
            (parent as? ViewGroup)?.removeView(this); onClosed()
        }.start()
        scrim.animate().alpha(0f).setDuration(240).start()
    }

    private companion object {
        /** Above the title, dp: with its 48 dp row, the title stands where it always has. */
        const val TOP = 17f
    }

    protected fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }
}

/**
 * Finding a town by name: the field, the line beneath it, one way out when there is one, and what was
 * found. Places and Esordio both ask with it, so a search reads and behaves the same in either.
 */
class TownSearch(
    private val c: Context, prompt: String, private val action: String,
    private val search: (String, (List<Place>?) -> Unit) -> Unit,
    private val choose: (Place) -> Unit,
) {
    val field = EditText(c)
    val note: TextView = Bits.run { c.words("", 13.5f, Palette.MUTED, 450).apply { setPadding(0, c.dp(12f).toInt(), 0, 0); visibility = View.GONE } }
    /** A champagne action under the note, when the note has a way out ("Open app settings"). */
    val noteAction: TextView = Bits.run { c.words("", 15f, Palette.CHAMPAGNE, 600).apply {
        minHeight = c.dp(48f).toInt(); gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
    } }
    val results = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var asked = ""

    init {
        with(Bits) {
            field.apply {
                hint = prompt
                setHintTextColor(Palette.FAINT); setTextColor(Palette.IVORY)
                typeface = Type.sans(c, 450); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
                background = Bits.round(Palette.RAISED, c.dp(16f))
                setPadding(c.dp(18f).toInt(), 0, c.dp(18f).toInt(), 0)
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                backgroundTintList = null
                setOnEditorActionListener { _, a, ev ->
                    if (a == EditorInfo.IME_ACTION_SEARCH || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { find(text.toString()); true } else false
                }
                // Search as you type, after a short pause: no need to find the Search key
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        pending?.let { handler.removeCallbacks(it) }
                        val q = s.toString()
                        pending = Runnable { find(q) }.also { handler.postDelayed(it, 380) }
                    }
                })
            }
        }
    }

    private fun find(q: String) {
        val s = q.trim()
        if (s == asked) return
        asked = s
        results.removeAllViews()
        if (s.length < 2) { say(""); return }
        say("Searching")
        search(s) { found ->
            if (asked != s) return@search
            results.removeAllViews()
            when {
                // Forgotten, so the Search key asks again rather than taking it as already answered
                found == null -> { asked = ""; say("Search isn't reachable right now. Check the connection and try again.") }
                found.isEmpty() -> say("No place found for “$s”. Try a nearby town or another spelling.")
                else -> {
                    say("")
                    found.forEach { p -> results.addView(Bits.run { c.placeRow(p.name, p.detail, action, onAction = { choose(p) }) }) }
                }
            }
        }
    }

    /** A line under the field, and optionally one action beneath it; an empty line clears both. */
    fun say(s: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        note.text = s; note.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        if (s.isNotEmpty() && actionLabel != null && onAction != null) {
            noteAction.text = actionLabel
            noteAction.contentDescription = actionLabel
            noteAction.setOnClickListener { onAction() }
            noteAction.visibility = View.VISIBLE
        } else {
            noteAction.setOnClickListener(null)
            noteAction.visibility = View.GONE
        }
    }

    /** Emptied, with nothing left waiting to be asked or answered. */
    fun clear() {
        field.setText("")
        stop()
        asked = ""
        results.removeAllViews()
    }

    /** A search still waiting out its pause is dropped with its screen, so it never runs on a closed one. */
    fun stop() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }
}

class PlacesSheet(
    context: Context,
    private val places: () -> List<Place>,
    private val current: () -> Int,
    private val tempOf: (Place) -> String?,
    search: (String, (List<Place>?) -> Unit) -> Unit,
    private val add: (Place) -> Unit,
    private val pick: (Int) -> Unit,
    private val remove: (Int) -> Unit,
    private val locate: () -> Unit,
) : Sheet(context, "Places"), Asker {

    private val towns: TownSearch = TownSearch(context, "Add a town or city", "Add", search) { p -> found(p) }
    private val saved = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        with(Bits) {
            val c = context
            body.addView(towns.field, LinearLayout.LayoutParams(-1, c.dp(54f).toInt()).apply { topMargin = c.dp(22f).toInt() })
            body.addView(towns.note)
            body.addView(towns.noteAction, LinearLayout.LayoutParams(-2, -2))
            body.addView(towns.results)
            body.addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = c.dp(48f).toInt()
                setPadding(0, c.dp(20f).toInt(), 0, c.dp(6f).toInt())
                contentDescription = "Use my location. $NEAR"
                addView(c.words("Use my location", 15f, Palette.CHAMPAGNE, 600))
                addView(c.words(NEAR, 12.5f, Palette.MUTED, 500).apply { setPadding(0, c.dp(4f).toInt(), 0, 0); setLineSpacing(0f, 1.2f) })
                setOnClickListener { locate() }
            })
            body.addView(c.label("Saved"))
            body.addView(saved)
        }
        render()
    }

    private fun found(p: Place) { add(p); towns.clear(); hideKeyboard() }

    private companion object { const val NEAR = "Your approximate area only, for the forecast there." }

    override fun render() {
        saved.removeAllViews()
        val list = places()
        list.forEachIndexed { i, p ->
            val detail = listOfNotNull(if (p.here) "Your location" else p.detail.takeIf { it.isNotEmpty() }, tempOf(p)).joinToString(" · ")
            saved.addView(Bits.run { context.placeRow(p.name, detail, if (list.size > 1) "Remove" else null, i == current(),
                onAction = if (list.size > 1) ({ remove(i) }) else null, onTap = { pick(i) }) })
        }
    }

    override fun say(s: String, actionLabel: String?, onAction: (() -> Unit)?) = towns.say(s, actionLabel, onAction)

    override fun onDetachedFromWindow() {
        towns.stop()
        super.onDetachedFromWindow()
    }
}

class SettingsSheet(
    context: Context, version: String, changed: () -> Unit, private val widget: () -> Unit,
) : Sheet(context, "Settings") {
    init {
        with(Bits) {
            with(Store) {
                val c = context
                // One settings order for every Cerniera app (29 Nov 2026): the app, family, look, technical, notes
                val order = com.cerniera.kit.SettingsOrder.Check.of(c)
                order.at("Temperature", Tier.APP)
                body.addView(c.label("Temperature"))
                body.addView(c.segments(listOf("°C", "°F"), if (c.fahrenheit) 1 else 0) { c.fahrenheit = it == 1; changed() })
                body.addView(c.label("Wind"))
                val units = listOf("mph", "kmh", "ms")
                body.addView(c.segments(listOf("mph", "km/h", "m/s"), units.indexOf(c.windUnit).coerceAtLeast(0)) { c.windUnit = units[it]; changed() })
                order.at("Fluido", Tier.FAMILY)
                body.addView(c.label("Fluido"))
                body.addView(c.toggle("Arrange by today", "On a wet day the rain leads; on a clear one, the light. One line under the glance says why, or names the dry hours between two showers and lights them on the curve.", c.arrange) { c.arrange = it; changed() })
                body.addView(c.toggle("Approdo", "When your next diary event has a place, the weather there at its time sits under the glance. The place comes from Partenza in Fold Widgets.", c.approdo) { c.approdo = it; changed() })
                body.addView(c.toggle("Ieri", "Yesterday traced faintly under today's curve, and a line under the glance when today runs 3° or more colder or warmer.", c.ieri) { c.ieri = it; changed() })
                body.addView(c.toggle("Share rain", "Your other Cerniera apps can see when rain is next due here, and how likely. Only times and chances, never the place.", c.shareRain) { c.shareRain = it; changed() })
                order.at("On your home screen", Tier.LOOK)
                body.addView(c.label("On your home screen"))
                body.addView(c.placeRow("Cielo's widget", if (SkyWidget.any(c)) "What it shows, and how it looks." else "The sky at a glance, at any size. Not on your home screen yet.",
                    if (SkyWidget.any(c)) "Change" else "Add", onAction = { widget() }))
                order.at("Motion", Tier.LOOK)
                body.addView(c.label("Motion"))
                body.addView(c.toggle("Aria", "Opening Cielo, the weather outside shapes how the page arrives: pieces drift in on the wind, rain drops onto the line, cloud veils the sun, and the click as it seats feels like the weather.", c.aria) { c.aria = it; changed() })
                body.addView(c.toggle("Concentrato", "Labels step back while you move fast, and a fast fold plays a shorter entrance.", c.concentrato) { c.concentrato = it; changed() })
                body.addView(c.toggle("Haptics", "A tick for each hour under your finger, a softer one at the edges of a dry spell, a tap when a pull will refresh, and a click as the sun seats.", c.haptics) { c.haptics = it; changed() })
                body.addView(c.toggle("Pull sound", "A soft note when a pull will refresh, and a lower one when the forecast lands. Silent when the phone is.", c.pullSound) { c.pullSound = it; changed() })
                order.at("Credits", Tier.NOTES)
                body.addView(c.words("Weather data by Open-Meteo.com, licensed CC BY 4.0. Your places are kept on this phone. Where they are goes to Open-Meteo for the forecast. To name a town, Cielo asks your phone's map service about your approximate area. Approdo sends both your next event's area, never its address.", 12.5f, Palette.FAINT, 450).apply {
                    setPadding(0, c.dp(30f).toInt(), 0, 0); setLineSpacing(0f, 1.25f)
                })
                body.addView(c.words("Cielo $version · Cerniera", 12.5f, Palette.FAINT, 450).apply { setPadding(0, c.dp(8f).toInt(), 0, 0) })
                about(c)
            }
        }
    }

    // ---- About: a quiet way out to the rest of Cerniera and the privacy policy (Play, 21 Dec 2026) ----
    private fun about(c: Context) = with(Bits) {
        body.addView(c.label("About"))
        body.addView(link(c, c.getString(R.string.more_from_cerniera_title), c.getString(R.string.more_from_cerniera_detail), R.string.url_play_developer))
        body.addView(View(c).apply { setBackgroundColor(Palette.HAIRLINE) }, LinearLayout.LayoutParams(-1, maxOf(1, c.dp(0.5f).toInt())))
        body.addView(link(c, c.getString(R.string.privacy_policy_title), null, R.string.url_privacy_policy))
    }

    /** One champagne row that leaves for the web: title, an optional line beneath, and ↗ at the edge. */
    private fun link(c: Context, title: String, detail: String?, url: Int): View = with(Bits) {
        val r = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(48f).toInt()
            setPadding(0, c.dp(10f).toInt(), 0, c.dp(10f).toInt())
            contentDescription = title + (detail?.let { ". $it" } ?: "") + ". Opens in the browser"
            setOnClickListener { open(c, c.getString(url)) }
        }
        val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        t.addView(c.words(title, 15.5f, Palette.CHAMPAGNE, 600))
        if (detail != null) t.addView(c.words(detail, 12.5f, Palette.MUTED, 500).apply {
            setPadding(0, c.dp(4f).toInt(), c.dp(12f).toInt(), 0); setLineSpacing(0f, 1.2f)
        })
        r.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(c.words("↗", 16f, Palette.CHAMPAGNE, 500).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO })
        r
    }

    /** Only an https address leaves Cielo, and a phone with no browser just stays put. */
    private fun open(c: Context, url: String) {
        runCatching {
            val u = Uri.parse(url)
            if (u.scheme != "https") return
            c.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/**
 * A sheet's panel that takes a downward pull for itself, read in dispatchTouchEvent so it sees every
 * touch before any child does: from the handle, the title, blank space, or the body at its top. A
 * body scrolled down hands on to the pull once the finger brings it back to the top. Released past a
 * third of its height, or flicked, the sheet closes; otherwise it settles back. (3 Dec 2026, the same
 * behaviour as the Kit's sheet.)
 */
@SuppressLint("ViewConstructor")
class PullFrame(c: Context, private val mayPull: (Float) -> Boolean, private val dim: (Float) -> Unit, private val close: () -> Unit) : FrameLayout(c) {
    private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
    private val flingMin = android.view.ViewConfiguration.get(c).scaledMinimumFlingVelocity * 6
    private var downX = 0f
    private var downY = 0f
    private var startY = 0f
    private var allowed = false
    private var dragging = false
    private var vt: android.view.VelocityTracker? = null

    private fun track(e: android.view.MotionEvent) {
        val raw = android.view.MotionEvent.obtain(e); raw.setLocation(e.rawX, e.rawY); vt?.addMovement(raw); raw.recycle()
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY; dragging = false
                allowed = mayPull(e.y)
                vt?.recycle(); vt = android.view.VelocityTracker.obtain(); track(e)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                track(e)
                if (dragging) {
                    val d = e.rawY - startY
                    translationY = if (d >= 0f) d else d / 6f
                    dim((1f - translationY.coerceAtLeast(0f) / height.coerceAtLeast(1)).coerceIn(0f, 1f))
                    return true
                }
                if (!allowed && mayPull(e.y)) { allowed = true; downX = e.rawX; downY = e.rawY }
                val dy = e.rawY - downY
                if (allowed && dy > slop && dy > kotlin.math.abs(e.rawX - downX)) {
                    dragging = true; startY = e.rawY
                    animate().cancel()
                    val cancel = android.view.MotionEvent.obtain(e); cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP -> if (dragging) {
                vt?.computeCurrentVelocity(1000)
                val v = vt?.yVelocity ?: 0f
                vt?.recycle(); vt = null; dragging = false
                if (translationY > height / 3f || v > flingMin) { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); close() }
                else settle()
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> if (dragging) { vt?.recycle(); vt = null; dragging = false; settle(); return true }
        }
        val handled = super.dispatchTouchEvent(e)
        if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) { vt?.recycle(); vt = null }
        return if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) true else handled
    }

    private fun settle() {
        animate().translationY(0f).setDuration(260).setInterpolator(Tween.EASE).start()
        dim(1f)
    }
}
