package com.fergusonconsultancy.cielo

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import android.window.OnBackInvokedDispatcher
import android.window.OnBackInvokedCallback
import androidx.core.util.Consumer
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo

class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var sky: SkyView
    private lateinit var hinge: Hinge
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var places = mutableListOf<Place>()
    private val forecasts = HashMap<String, Forecast>()
    private val busy = HashSet<String>()
    private val failed = HashSet<String>()
    private var wide = false
    private var mainScreen = false
    private var sheet: Sheet? = null
    /** The bars, the cutout and the keyboard, in the window: every sheet stands clear of them. */
    private var edges = android.graphics.Insets.NONE
    /** The widget's sheet when the launcher opened it on a widget held down: closing it goes back there. */
    private var reconfigured: Sheet? = null
    private var arrived = false
    /** Cielo with no places yet, asking where to look; null once it knows. */
    private var esordio: EsordioView? = null
    private val feel by lazy { Feel(this) }
    /** The place a pull asked for: when its forecast lands, the answering note plays. */
    private var pulledFor: String? = null
    /** True once the kept forecasts are read (off the main thread): until then nothing is fetched afresh. */
    private var hydrated = false

    /**
     * False only when Cielo opened on a crash report instead of the sky: Android still sends every callback,
     * and one that reached for the page would close the report too, and Cielo with it, on every open.
     */
    private val made get() = ::hinge.isInitialized && ::sky.isInitialized

    /**
     * Work for Cielo's worker thread, dropped once the screen is gone: a forecast landing after
     * Cielo was closed must not reach a dead view or a shut executor.
     */
    private fun runIo(work: () -> Unit) {
        if (isDestroyed || io.isShutdown) return
        try { io.execute(work) } catch (_: RejectedExecutionException) {}
    }

    /** Back on the main thread, only while the screen is still there and not on its way out. */
    private fun postUi(work: () -> Unit) {
        main.post { if (!isDestroyed && !isFinishing) work() }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        com.cerniera.kit.Crash.install(this, "Cielo")
        if (com.cerniera.kit.Crash.show(this, "Cielo")) return
        window.setDecorFitsSystemWindows(false)
        // Android 15 and later draw the bars clear by themselves (edge to edge); before that, the theme
        // no longer says so (the attributes are deprecated), so the window is told here
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) clearBars()
        hinge = Hinge(this)
        Store.settle(this)
        places = Store.places(this)

        root = FrameLayout(this)
        sky = SkyView(this)
        root.addView(sky, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            // Android can send the same insets again and again; the page is laid out afresh only when they differ
            val moved = sky.topInset != bars.top.toFloat() || sky.bottomInset != bars.bottom.toFloat() ||
                sky.leftInset != bars.left.toFloat() || sky.rightInset != bars.right.toFloat()
            sky.topInset = bars.top.toFloat(); sky.bottomInset = bars.bottom.toFloat()
            sky.leftInset = bars.left.toFloat(); sky.rightInset = bars.right.toFloat()
            edges = android.graphics.Insets.of(bars.left, bars.top, bars.right, maxOf(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom))
            sheet?.place(wide, edges)
            esordio?.place(bars.left, bars.top, bars.right, bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
            if (moved) sky.refreshData()
            insets
        }

        wide = resources.configuration.screenWidthDp >= 600
        mainScreen = com.cerniera.kit.Hinge.unfolded(this)
        sky.places = places
        // Tests only, debug builds: --es showers "now=9;10-11:80,16-19:80" lays an invented showery day
        // over the real forecast (Schiarita)
        val showers = if (BuildConfig.DEBUG) intent?.getStringExtra("showers") else null
        if (showers == null) sky.forecastOf = { forecasts[it.id] }
        else {
            val made = HashMap<String, Pair<Forecast, Forecast>>()
            sky.forecastOf = { p -> forecasts[p.id]?.let { f ->
                (made[p.id]?.takeIf { it.first === f } ?: (f to (Schiarita.standIn(f, showers) ?: f)).also { made[p.id] = it }).second
            } }
        }
        sky.onPlaces = { showPlaces() }
        sky.onSettings = { showSettings() }
        sky.onRefresh = { pulled(it) }
        sky.onArmed = { with(Store) { feel.armed(haptics, pullSound) } }
        sky.onPage = { with(Store) { page = it } }
        applySettings()
        sky.setPage(with(Store) { page })
        if (places.isEmpty()) debut()
        if (saved == null) fromHome(intent)
        // Tests only, debug builds: --es open places opens the Places sheet (the header is drawn,
        // so inside a pop-up window it can't be tapped by position)
        if (BuildConfig.DEBUG && intent?.getStringExtra("open") == "places") root.post { showPlaces() }
        if (BuildConfig.DEBUG && intent?.getStringExtra("open") == "settings") root.post { showSettings() }
        if (BuildConfig.DEBUG && intent?.getStringExtra("open") == "widget") root.post { showWidget() }
        // Tests only, debug builds: --es landing "Title|Place|lat|lon|minutes" stands in for Partenza
        if (BuildConfig.DEBUG) intent?.getStringExtra("landing")?.let { Approdo.inject(this, it) }
        // Tests only, debug builds: --es ieri -4 stands in a yesterday 4° warmer than today (none clears)
        if (BuildConfig.DEBUG) intent?.getStringExtra("ieri")?.let { Ieri.inject(this, it); sky.ieriShift = Ieri.shift(this); sky.refreshData() }
        // Tests only, debug builds: --es aria "wind=45,dir=250,rain=3,cloud=80,vis=900,night=1" stands in
        // for the air, and --es freeze 380 holds the entrance at 380 ms so it can be photographed
        if (BuildConfig.DEBUG) {
            intent?.getStringExtra("aria")?.let { sky.ariaInject = Aria.parse(it) }
            Tween.freezeMs = intent?.getStringExtra("freeze")?.toFloatOrNull()
        }
        // Tests only, debug builds: --es flex half stands the phone half open, the crease across the
        // middle of the glass (an ordinary emulator has no hinge; flex.sh uses one that does)
        if (BuildConfig.DEBUG && intent?.getStringExtra("flex") == "half") sky.post {
            flexFixed = true; sky.pose(android.graphics.RectF(0f, sky.height / 2f, sky.width.toFloat(), sky.height / 2f))
        }
        hydrate()
    }

    @Suppress("DEPRECATION")
    private fun clearBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
    }

    /**
     * The kept forecasts are read and parsed on the worker thread, so the first frame never waits on
     * them; the page arrives the moment they land. Only then is anything stale fetched afresh.
     */
    private fun hydrate() {
        val list = places.toList()
        runIo {
            val kept = list.mapNotNull { p -> runCatching { Weather.cached(this, p) }.getOrNull()?.let { p.id to it } }
            postUi {
                // A fresh fetch that landed first wins over the kept copy
                kept.forEach { (id, f) -> if (id !in forecasts) forecasts[id] = f }
                hydrated = true
                push()
                if (forecasts.isNotEmpty() && !arrived) { arrived = true; sky.arrive() }
                refreshAll()
            }
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        if (made) fromHome(i)
    }

    /**
     * Opened from the home screen's widget: Cielo turns to the place the widget shows. Or from the launcher's
     * own "settings" on a widget held down: what it shows and how it looks.
     */
    private fun fromHome(i: Intent?) {
        if (i?.action == android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) {
            val id = i.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
            setResult(RESULT_OK, Intent().putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            root.post { showWidget(); reconfigured = sheet }
            return
        }
        if (!SkyWidget.tapped(this, i) || places.isEmpty()) return
        sheet?.close()
        choose(places.indexOfFirst { it.here }.coerceAtLeast(0))
    }

    private var unitsDrawn: Units? = null

    private fun applySettings() = with(Store) {
        sky.units = Units(fahrenheit, windUnit)
        // The widget is in Cielo's units: a change here reaches it at once
        sky.units.let { if (unitsDrawn != null && unitsDrawn != it) SkyWidget.refresh(this@MainActivity); unitsDrawn = it }
        sky.hapticsOn = haptics
        sky.concentratoOn = concentrato
        sky.ariaOn = aria
        land()
        sky.arrangeOn = arrange
        sky.ieriOn = ieri
        sky.ieriShift = Ieri.shift(this@MainActivity)
        if (RainJob.wanted(this@MainActivity)) RainJob.schedule(this@MainActivity) else RainJob.cancel(this@MainActivity)
        runCatching { contentResolver.notifyChange(RainProvider.URI, null) }
        sky.refreshData()
    }

    // ---- data ----
    private fun stale(p: Place) = forecasts[p.id]?.let {
        // A forecast kept before Giorno has no wind or feels-like for the coming days: ask again now
        System.currentTimeMillis() - it.fetched > 10 * 60_000 || it.dWind.isEmpty()
    } ?: true

    private fun refresh(p: Place, force: Boolean = false) {
        if (p.id in busy || (!force && !stale(p))) return
        // The place that follows you waits for the fix, so it isn't fetched for where you were
        if (p.here && following && !force) return
        busy += p.id; push()
        runIo {
            val f = runCatching { Weather.refresh(this, p) }
                // Debug builds only: why, for the tests to say
                .onFailure { e -> if (BuildConfig.DEBUG) runCatching { java.io.File(filesDir, "failed.txt").writeText("${p.name}: $e at ${e.stackTrace.firstOrNull { it.className.startsWith("com.") }}") } }
                .getOrNull()
            postUi {
                busy -= p.id
                if (f != null) { forecasts[p.id] = f; failed -= p.id } else failed += p.id
                if (pulledFor == p.id) { pulledFor = null; if (f != null) with(Store) { feel.landed(pullSound) } }
                push()
                // The first place's forecast, or word that it couldn't be had: the sky takes over either way
                if (esordio?.opening == true) debutOver()
                if (f != null && !arrived) { arrived = true; sky.arrive() }
                (sheet as? PlacesSheet)?.render()
                (sheet as? WidgetSheet)?.draw()
            }
        }
    }

    /**
     * Approdo: the next event's place from Partenza, the weather there at its time, shown on the
     * page for where you are (or the first page). Cheap when nothing changed: the answer is kept
     * for half an hour.
     */
    private var landing = false
    private fun land() {
        if (!with(Store) { approdo }) { sky.approdo = null; sky.approdoPage = -1; sky.refreshData(); return }
        if (landing) return
        landing = true
        runIo {
            val t = runCatching { Approdo.landing(this)?.let { Approdo.there(this, it) } }.getOrNull()
            postUi {
                landing = false
                val pageFor = places.indexOfFirst { it.here }.takeIf { it >= 0 } ?: 0
                if (sky.approdo?.stamp != t?.stamp || sky.approdoPage != pageFor) {
                    sky.approdo = t; sky.approdoPage = if (t == null) -1 else pageFor
                    sky.refreshData()
                }
            }
        }
    }

    private fun refreshAll() {
        if (!hydrated) return
        // The place on screen first, then the rest
        places.getOrNull(sky.page)?.let { refresh(it) }
        places.forEach { refresh(it) }
    }

    private fun push() {
        sky.busy = busy.toSet(); sky.failed = failed.toSet()
        sky.refreshData()
    }

    /** A pull: the page's forecast, and where you are now if Cielo may know it. */
    private fun pulled(p: Place) {
        pulledFor = p.id
        if (p.here && mayLocate()) follow(refreshHere = true)
        else { refresh(p, force = true); follow() }
    }

    private val ticker = object : Runnable {
        override fun run() {
            // While the app is open, the place that follows you is checked every quarter of an hour
            if (System.currentTimeMillis() - lastFix > 15 * 60_000) follow()
            refreshAll(); land(); sky.invalidate(); main.postDelayed(this, 60_000)
        }
    }

    /**
     * Aria: a session is a fresh start or a return after half an hour away (the weather has had time
     * to change), so the page arrives again, shaped by the air outside. Quicker returns carry on as left.
     */
    private var leftAt = 0L

    override fun onStart() {
        super.onStart()
        if (arrived && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt >= 30 * 60_000L) sky.arrive()
        leftAt = 0L
        // Null only when Cielo opened on a crash report instead of the sky
        if (made) tracker = WindowInfoTrackerCallbackAdapter(WindowInfoTracker.getOrCreate(this)).also {
            it.addWindowLayoutInfoListener(this, mainExecutor, onPosture)
        }
    }

    // ---- flex mode: the phone half open, the crease across ----
    private var tracker: WindowInfoTrackerCallbackAdapter? = null
    private var flexFixed = false
    private val onPosture = Consumer<WindowLayoutInfo> { posture(it) }
    private var posing: Runnable? = null

    /**
     * Half open, the page gathers either side of the crease; flat or closed again, it goes back at
     * once. Going in waits a moment, since every opening and closing passes through half open.
     */
    private fun posture(info: WindowLayoutInfo) {
        if (flexFixed) return
        val at = IntArray(2).also { sky.getLocationInWindow(it) }
        val crease = Flex.crease(info)?.let { Flex.inView(it, at[0], at[1]) }
        posing?.let { main.removeCallbacks(it) }; posing = null
        if (crease == null || sky.crease != null || !arrived) { sky.pose(crease); return }
        posing = Runnable { posing = null; sky.pose(crease) }.also { main.postDelayed(it, Flex.SETTLE) }
    }

    override fun onStop() {
        super.onStop()
        tracker?.removeWindowLayoutInfoListener(onPosture); tracker = null
        posing?.let { main.removeCallbacks(it) }; posing = null
        leftAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        if (!made) return
        hinge.start()
        // Opening the app is the moment you most likely moved (Sheffield, 28 Nov 2026)
        if (System.currentTimeMillis() - lastFix > 2 * 60_000) follow()
        main.removeCallbacks(ticker); main.post(ticker)
    }

    override fun onDestroy() {
        cancelFixes()
        locating = null
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        feel.release()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        if (!made) return
        hinge.stop()
        main.removeCallbacks(ticker)
        // A fix still in flight is let go: Cielo isn't on screen to use it, and the radio can rest
        cancelFixes()
    }

    // ---- the fold ----
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!made) return
        wide = c.screenWidthDp >= 600
        // A fold changes the screen itself, not just which way up it is or how much of it Cielo
        // has: split screen or a pop-up window on the main screen is not a fold (Kit PR #7)
        val nowMain = com.cerniera.kit.Hinge.unfolded(this)
        if (nowMain != mainScreen) {
            mainScreen = nowMain
            sheet?.close()
            sky.folded(open = nowMain, speed = hinge.speed(opening = nowMain))
        }
        sheet?.place(wide, edges)
        sky.refreshData()
    }

    // ---- sheets ----
    private fun show(s: Sheet) {
        sheet?.close()
        sheet = s
        val letBackGo = backCloses(s)
        s.onClosed = {
            letBackGo()
            if (sheet === s) sheet = null
            if (locating === s) locating = null
            if (reconfigured === s) { reconfigured = null; finish() }
        }
        root.addView(s, FrameLayout.LayoutParams(-1, -1))
        s.post { s.place(wide, edges); s.open() }
    }

    // ---- Esordio: the first time, with nowhere to look yet ----
    private fun debut() {
        sky.visibility = View.INVISIBLE
        lateinit var e: EsordioView
        e = EsordioView(this,
            search = { q, done -> runIo { val r = runCatching { Weather.search(q) }.getOrNull(); postUi { if (!e.closing && !e.opening) done(r) } } },
            pick = { p ->
                // Named by hand: a search for where the phone is, if one is still running, is let go
                cancelFixes(); locating = null
                places += p; Store.savePlaces(this, places)
                choose(places.size - 1)
                refresh(p, force = true)
                e.render()
            },
            locate = { askLocation(e) },
            chosen = { places.firstOrNull() },
        )
        esordio = e
        root.addView(e, FrameLayout.LayoutParams(-1, -1))
    }

    private fun debutOver() {
        val e = esordio ?: return
        esordio = null
        if (locating === e) locating = null
        sky.visibility = View.VISIBLE
        e.leave { root.removeView(e) }
    }

    /**
     * While a sheet is up, Back closes it rather than Cielo. An app built for Android 16 is never sent
     * onBackPressed there (Mechack, 22 Dec 2026, on the Fold and the S22 Ultra: Back in Places closed
     * Cielo), so from Android 13 each sheet asks for Back itself and gives it up once closed. The
     * keyboard, opened later, still goes first.
     */
    private fun backCloses(s: Sheet): () -> Unit {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return {}
        val back = OnBackInvokedCallback { s.close() }
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        return { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back) }
    }

    private fun showPlaces() {
        lateinit var ps: PlacesSheet
        ps = PlacesSheet(this,
            places = { places }, current = { sky.page },
            tempOf = { p -> forecasts[p.id]?.let { sky.units.t(it.temp) } },
            search = { q, done -> runIo { val r = runCatching { Weather.search(q) }.getOrNull(); postUi { if (!ps.closing) done(r) } } },
            add = { p ->
                val at = places.indexOfFirst { it.id == p.id }
                if (at < 0) { places += p; Store.savePlaces(this, places) }
                choose(if (at < 0) places.size - 1 else at)
                refresh(p, force = true)
                ps.render()
            },
            pick = { i -> choose(i); ps.close() },
            remove = { i ->
                if (places.size > 1) {
                    val gone = places.removeAt(i)
                    forecasts.remove(gone.id)
                    Store.savePlaces(this, places)
                    sky.places = places
                    sky.setPage(minOf(sky.page, places.size - 1))
                    ps.render()
                }
            },
            locate = { askLocation(ps) },
        )
        show(ps)
    }

    private fun choose(i: Int) {
        sky.places = places
        sky.refreshData()
        sky.setPage(i, animate = true)
        with(Store) { page = i }
    }

    private fun showWidget() = show(WidgetSheet(this) { reconfigured = null; showPlaces() })

    private fun showSettings() = show(SettingsSheet(this, BuildConfig.VERSION_NAME + " · build " + BuildConfig.BUILD, { applySettings() },
        widget = { showWidget() }))

    @Deprecated("Back closes a sheet first: Android 12 only, see backCloses")
    override fun onBackPressed() {
        val s = sheet
        if (s != null && !s.closing) s.close() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---- location ----
    // Asked for once, from Esordio ("Where I am") or Places ("Use my location"). After that the place it makes follows you:
    // re-checked when Cielo opens, every quarter of an hour while it's open, and on a pull.
    private var locating: Asker? = null
    private var following = false
    private var lastFix = 0L

    private fun mayLocate() = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askLocation(ps: Asker) {
        locating = ps
        if (mayLocate()) locate(ps)
        else requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 7)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code != 7) return
        val ps = locating?.takeIf { !it.closing } ?: return
        when {
            results.firstOrNull() == PackageManager.PERMISSION_GRANTED -> locate(ps)
            // Refused with "Don't ask again" (or twice): Android won't show the question any more, so
            // the only way back is the app's own page in the phone's settings
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) ->
                ps.say("Location is off for Cielo. Search for the place instead, or allow location for Cielo in the phone's settings.",
                    "Open app settings") { openAppSettings() }
            // Refused once: Android will ask again, so the way back is the words just tapped
            else -> ps.say("Cielo wasn't given your location. Search for the town instead, or tap “${if (ps is EsordioView) "Where I am" else "Use my location"}” to be asked again.")
        }
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** "Where I am" in Esordio, "Use my location" in Places: makes the place that follows you, or moves it here. */
    private fun locate(ps: Asker) {
        ps.say("Finding where you are")
        ps.finding()
        // The place is still made if the sheet has closed meanwhile (that was the ask); only the sheet's
        // own words and list are left alone once it is on its way out
        fun live() = !ps.closing && !isDestroyed
        val ok = fix { loc ->
            if (isDestroyed) return@fix
            if (loc == null) { if (live()) ps.say("Couldn't find where you are. Search for the place instead."); return@fix }
            runIo {
                val name = nameOf(loc, null)
                postUi {
                    // Esordio was answered by name while the fix was being named: that answer stands
                    if ((ps as? EsordioView)?.opening == true) return@postUi
                    lastFix = System.currentTimeMillis()
                    val p = Place("here", name, "Your location", loc.latitude, loc.longitude, here = true)
                    val at = places.indexOfFirst { it.here }
                    if (at >= 0) { places[at] = p; forecasts.remove("here") } else places.add(0, p)
                    Store.savePlaces(this, places)
                    choose(places.indexOfFirst { it.here })
                    refresh(p, force = true)
                    if (live()) { ps.say(""); ps.render() }
                }
            }
        }
        if (!ok) ps.say("Location services are off. Turn them on, or search for the place instead.")
    }

    /**
     * Quietly moves the place that follows you to where the phone is. Only when that place exists
     * and location was allowed: Cielo never asks for it here. A move under 3 km is left alone, since a
     * coarse fix wanders that much; the name is still corrected. [refreshHere] fetches its forecast
     * even when it hasn't moved (a pull on that page).
     */
    private fun follow(refreshHere: Boolean = false) {
        val old = places.firstOrNull { it.here } ?: return
        if (!mayLocate()) { if (refreshHere) refresh(old, force = true); return }
        if (following) return
        following = true; lastFix = System.currentTimeMillis()
        sky.locating = true; sky.invalidate()
        fun finish(p: Place?, moved: Boolean) {
            following = false; sky.locating = false
            val now = p ?: places.firstOrNull { it.here }
            if (now != null) refresh(now, force = moved || refreshHere)
            push()
        }
        val ok = fix { loc ->
            if (loc == null) { finish(null, false); return@fix }
            val d = FloatArray(1)
            Location.distanceBetween(old.lat, old.lon, loc.latitude, loc.longitude, d)
            val moved = d[0] > 3_000f
            runIo {
                val name = nameOf(loc, old.name.takeIf { !moved })
                postUi {
                    val at = places.indexOfFirst { it.here }
                    if (at < 0) { finish(null, false); return@postUi }
                    val p = if (moved) Place("here", name, "Your location", loc.latitude, loc.longitude, here = true)
                            else Place("here", name, "Your location", old.lat, old.lon, here = true)
                    if (moved || name != old.name) {
                        places[at] = p
                        if (moved) forecasts.remove("here")
                        Store.savePlaces(this, places)
                        sky.places = places
                    }
                    finish(p, moved)
                    (sheet as? PlacesSheet)?.render()
                (sheet as? WidgetSheet)?.draw()
                }
            }
        }
        if (!ok) finish(null, false)
    }

    /** A fix in flight: its signal (to stop the radio) and its 12 s timeout. */
    private class Fix(val signal: CancellationSignal) { var timeout: Runnable? = null }
    private val fixes = mutableListOf<Fix>()

    /**
     * One coarse fix, answered on the main thread, or the last known place after 12 s (the request is
     * then cancelled, not left running). False if location is off. [cancelFixes] stops it silently.
     */
    @Suppress("MissingPermission")
    private fun fix(use: (Location?) -> Unit): Boolean {
        val lm = getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return false
        val f = Fix(CancellationSignal())
        fixes += f
        var done = false
        fun lastKnown() = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        fun once(loc: Location?) {
            if (done || f !in fixes) return
            done = true
            fixes -= f
            f.timeout?.let { main.removeCallbacks(it) }
            if (!isDestroyed) use(loc)
        }
        runCatching { lm.getCurrentLocation(provider, f.signal, mainExecutor) { once(it) } }
            .onFailure { once(lastKnown()) }
        if (!done) {
            val t = Runnable { f.signal.cancel(); once(lastKnown()) }
            f.timeout = t
            main.postDelayed(t, 12_000)
        }
        return true
    }

    /**
     * Stops every fix in flight without answering it (Cielo left the screen), and puts back what
     * was waiting on one: the header's locating mark, and "Finding where you are" in Places.
     */
    private fun cancelFixes() {
        if (fixes.isEmpty()) return
        fixes.toList().forEach { f -> f.timeout?.let { main.removeCallbacks(it) }; runCatching { f.signal.cancel() } }
        fixes.clear()
        if (following) {
            following = false
            lastFix = 0L   // so coming back checks again at once
            if (::sky.isInitialized) { sky.locating = false; sky.invalidate() }
        }
        locating?.takeIf { !it.closing }?.say("")
    }

    /**
     * The town or city, not the county: a coarse fix often lands between addresses, and the first
     * answer then names only the county ("West Yorkshire"), so the first few are read for a town.
     * Network work: never on the main thread (Geo waits at most 5 s).
     */
    private fun nameOf(loc: Location, keep: String?): String {
        val all = Geo.at(this, loc.latitude, loc.longitude, 5)
        return all.firstNotNullOfOrNull { it.locality } ?: all.firstNotNullOfOrNull { it.subLocality } ?: keep
            ?: all.firstNotNullOfOrNull { it.subAdminArea } ?: "Here"
    }

}
