package com.fergusonconsultancy.cielo

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowInsets
import android.widget.FrameLayout
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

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
    private var bottomInset = 0
    private var arrived = false
    private val feel by lazy { Feel(this) }
    /** The place a pull asked for: when its forecast lands, the answering note plays. */
    private var pulledFor: String? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        com.cerniera.kit.Crash.install(this, "Cielo")
        if (com.cerniera.kit.Crash.show(this, "Cielo")) return
        window.setDecorFitsSystemWindows(false)
        hinge = Hinge(this)
        places = Store.places(this)
        places.forEach { p -> Weather.cached(this, p)?.let { forecasts[p.id] = it } }

        root = FrameLayout(this)
        sky = SkyView(this)
        root.addView(sky, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            sky.topInset = bars.top.toFloat(); sky.bottomInset = bars.bottom.toFloat()
            sky.leftInset = bars.left.toFloat(); sky.rightInset = bars.right.toFloat()
            bottomInset = maxOf(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
            sheet?.place(wide, bottomInset)
            sky.refreshData()
            insets
        }

        wide = resources.configuration.screenWidthDp >= 600
        mainScreen = com.cerniera.kit.Hinge.unfolded(this)
        sky.places = places
        // Tests only, debug builds: --es showers "now=9;10-11:80,16-19:80" lays an invented showery day
        // over the real forecast (Schiarita)
        val showers = if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) intent?.getStringExtra("showers") else null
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
        if (forecasts.isNotEmpty()) { arrived = true; sky.arrive() }
        // Tests only, debug builds: --es open places opens the Places sheet (the header is drawn,
        // so inside a pop-up window it can't be tapped by position)
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
            intent?.getStringExtra("open") == "places") root.post { showPlaces() }
        // Tests only, debug builds: --es landing "Title|Place|lat|lon|minutes" stands in for Partenza
        intent?.getStringExtra("landing")?.let { Approdo.inject(this, it) }
        // Tests only, debug builds: --es ieri -4 stands in a yesterday 4° warmer than today (none clears)
        intent?.getStringExtra("ieri")?.let { Ieri.inject(this, it); sky.ieriShift = Ieri.shift(this); sky.refreshData() }
        // Tests only, debug builds: --es aria "wind=45,dir=250,rain=3,cloud=80,vis=900,night=1" stands in
        // for the air, and --es freeze 380 holds the entrance at 380 ms so it can be photographed
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            intent?.getStringExtra("aria")?.let { sky.ariaInject = Aria.parse(it) }
            Tween.freezeMs = intent?.getStringExtra("freeze")?.toFloatOrNull()
            if (intent?.getStringExtra("aria") != null && forecasts.isNotEmpty()) sky.arrive()
        }
    }

    private fun applySettings() = with(Store) {
        sky.units = Units(fahrenheit, windUnit)
        sky.hapticsOn = haptics
        sky.concentratoOn = concentrato
        sky.ariaOn = aria
        land()
        sky.arrangeOn = arrange
        sky.ieriOn = ieri
        sky.ieriShift = Ieri.shift(this@MainActivity)
        if (shareRain) RainJob.schedule(this@MainActivity) else RainJob.cancel(this@MainActivity)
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
        io.execute {
            val f = runCatching { Weather.refresh(this, p) }.getOrNull()
            main.post {
                busy -= p.id
                if (f != null) { forecasts[p.id] = f; failed -= p.id } else failed += p.id
                if (pulledFor == p.id) { pulledFor = null; if (f != null) with(Store) { feel.landed(pullSound) } }
                push()
                if (f != null && !arrived) { arrived = true; sky.arrive() }
                (sheet as? PlacesSheet)?.render()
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
        io.execute {
            val t = runCatching { Approdo.landing(this)?.let { Approdo.there(this, it) } }.getOrNull()
            main.post {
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
    }

    override fun onStop() {
        super.onStop()
        leftAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        hinge.start()
        // Opening the app is the moment you most likely moved (Sheffield, 28 Nov 2026)
        if (System.currentTimeMillis() - lastFix > 2 * 60_000) follow()
        main.removeCallbacks(ticker); main.post(ticker)
    }

    override fun onDestroy() {
        super.onDestroy()
        feel.release()
    }

    override fun onPause() {
        super.onPause()
        hinge.stop()
        main.removeCallbacks(ticker)
    }

    // ---- the fold ----
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        wide = c.screenWidthDp >= 600
        // A fold changes the screen itself, not just which way up it is or how much of it Cielo
        // has: split screen or a pop-up window on the main screen is not a fold (Kit PR #7)
        val nowMain = com.cerniera.kit.Hinge.unfolded(this)
        if (nowMain != mainScreen) {
            mainScreen = nowMain
            sheet?.close()
            sky.folded(open = nowMain, speed = hinge.speed(opening = nowMain))
        }
        sky.refreshData()
    }

    // ---- sheets ----
    private fun show(s: Sheet) {
        sheet?.close()
        sheet = s
        s.onClosed = { if (sheet === s) sheet = null }
        root.addView(s, FrameLayout.LayoutParams(-1, -1))
        s.post { s.place(wide, bottomInset); s.open() }
    }

    private fun showPlaces() {
        lateinit var ps: PlacesSheet
        ps = PlacesSheet(this,
            places = { places }, current = { sky.page },
            tempOf = { p -> forecasts[p.id]?.let { sky.units.t(it.temp) } },
            search = { q, done -> io.execute { val r = runCatching { Weather.search(q) }.getOrNull(); main.post { done(r) } } },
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

    private fun showSettings() = show(SettingsSheet(this, "1.0." + versionCode(), { applySettings() },
        rain = { done ->
            // Scroscio's test asks for the place on screen
            val p = places.getOrNull(sky.page) ?: places.first()
            io.execute { val k = Scroscio.check(this, p); main.post { done(k) } }
        }))

    private fun versionCode() = runCatching { packageManager.getPackageInfo(packageName, 0).longVersionCode }.getOrDefault(0L)

    @Deprecated("Back closes a sheet first")
    override fun onBackPressed() {
        val s = sheet
        if (s != null && !s.closing) s.close() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---- location ----
    // Asked for once, from Places ("Use my location"). After that the place it makes follows you:
    // re-checked when Cielo opens, every quarter of an hour while it's open, and on a pull.
    private var locating: PlacesSheet? = null
    private var following = false
    private var lastFix = 0L

    private fun mayLocate() = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askLocation(ps: PlacesSheet) {
        locating = ps
        if (mayLocate()) locate(ps)
        else requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 7)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        val ps = locating ?: return
        if (code == 7 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) locate(ps)
        else ps.say("Location is off for Cielo. Search for the place instead, or allow location in the phone's settings.")
    }

    /** "Use my location" in Places: makes the place that follows you, or moves it here. */
    private fun locate(ps: PlacesSheet) {
        ps.say("Finding where you are")
        val ok = fix { loc ->
            if (loc == null) { ps.say("Couldn't find where you are. Search for the place instead."); return@fix }
            io.execute {
                val name = nameOf(loc, null)
                main.post {
                    lastFix = System.currentTimeMillis()
                    val p = Place("here", name, "Your location", loc.latitude, loc.longitude, here = true)
                    val at = places.indexOfFirst { it.here }
                    if (at >= 0) { places[at] = p; forecasts.remove("here") } else places.add(0, p)
                    Store.savePlaces(this, places)
                    choose(places.indexOfFirst { it.here })
                    refresh(p, force = true)
                    ps.say(""); ps.render()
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
            io.execute {
                val name = nameOf(loc, old.name.takeIf { !moved })
                main.post {
                    val at = places.indexOfFirst { it.here }
                    if (at < 0) { finish(null, false); return@post }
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
                }
            }
        }
        if (!ok) finish(null, false)
    }

    /** One coarse fix, answered on the main thread, or null after 12 s. False if location is off. */
    @Suppress("MissingPermission")
    private fun fix(use: (Location?) -> Unit): Boolean {
        val lm = getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return false
        var done = false
        fun once(loc: Location?) { if (!done) { done = true; use(loc) } }
        runCatching { lm.getCurrentLocation(provider, null, mainExecutor) { once(it) } }
            .onFailure { once(runCatching { lm.getLastKnownLocation(provider) }.getOrNull()) }
        main.postDelayed({ if (!done) once(runCatching { lm.getLastKnownLocation(provider) }.getOrNull()) }, 12_000)
        return true
    }

    /**
     * The town or city, not the county: a coarse fix often lands between addresses, and the first
     * answer then names only the county ("West Yorkshire"), so the first few are read for a town.
     * Network work: never on the main thread.
     */
    private fun nameOf(loc: Location, keep: String?): String = runCatching {
        @Suppress("DEPRECATION")
        val all = Geocoder(this, Locale.UK).getFromLocation(loc.latitude, loc.longitude, 5).orEmpty()
        all.firstNotNullOfOrNull { it.locality } ?: all.firstNotNullOfOrNull { it.subLocality } ?: keep ?: all.firstNotNullOfOrNull { it.subAdminArea }
    }.getOrNull() ?: keep ?: "Here"

}
