package com.fergusonconsultancy.cielo

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle

/**
 * Unisono (14 Dec 2026). Mechack: "the weather widget takes Cielo's forecast and place."
 *
 * Fold Widgets' weather widget and Momento used to fetch their own forecast for a place fixed in
 * the widget's settings, while Momento's rain note came from Cielo's place, so the two could
 * disagree side by side. Now there is one forecast: Cielo's home place ("Your location" when set,
 * otherwise the first place, the same one [RainProvider] shares) and the very JSON Cielo keeps
 * for it. Fold Widgets reads it here instead of asking Open-Meteo itself.
 *
 * `content://com.cerniera.cielo.sky/home`, one row: name, lat, lon, here (0/1), fetched (epoch
 * ms) and forecast (Open-Meteo's JSON as Cielo stored it: wind in km/h, yesterday at the front).
 * `call("refresh", maxAgeMs)` fetches the home place first if Cielo's copy is older than that,
 * so the widget's half-hourly job keeps both fresh with one request.
 *
 * Accordo (22 Dec 2026): Sveglia reads it too, so the line under the ringing time, Mattina and
 * Diurno all speak from this one forecast, for this place.
 *
 * Unlike the rain, this carries the place, so only those two may read it ([READERS]), known by their
 * signing certificates too (the Kit's FamilyRules.CERTS). Google Play signs with a key of its own: when
 * either goes there, that certificate must be added in the Kit first. Any other caller gets an empty cursor. After every refresh Cielo tells Fold Widgets ([tell]), so a forecast
 * fetched while Cielo is open reaches the widget at once.
 */
class Unisono : ContentProvider() {

    override fun onCreate() = true

    /** By name and by signing certificate: outside Google Play, anyone can give an app Fold Widgets' name. */
    private fun allowed(): Boolean {
        val c = context ?: return false
        return reads(callingPackage) && com.cerniera.kit.Family.isKin(c, callingPackage, android.os.Binder.getCallingUid())
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val out = MatrixCursor(COLUMNS)
        val c = context ?: return out
        out.setNotificationUri(c.contentResolver, URI)
        if (!allowed()) return out
        val home = RainProvider.home(c) ?: return out
        val raw = Store.prefs(c).getString("f_" + home.id, null) ?: return out
        val fetched = runCatching { org.json.JSONObject(raw).optLong("fetched", 0L) }.getOrDefault(0L)
        out.addRow(arrayOf<Any>(home.name, home.lat, home.lon, if (home.here) 1 else 0, fetched, raw))
        return out
    }

    /** "refresh": fetch the home place if Cielo's copy is older than [arg] ms (default 30 min). */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        if (!allowed() || method != "refresh") return null
        val maxAge = arg?.toLongOrNull() ?: (30 * 60_000L)
        val home = RainProvider.home(c) ?: return Bundle().apply { putBoolean("ok", false) }
        val have = Weather.cached(c, home)
        val ok = if (have != null && !stale(have.fetched, System.currentTimeMillis(), maxAge)) true
            else fetchWithin(c, home, TIMEOUT_MS)
        return Bundle().apply { putBoolean("ok", ok) }
    }

    /**
     * The fetch runs on Cielo's own thread and the reader waits at most [ms] for it: a slow network
     * never holds the reader's thread, and the abandoned fetch is cancelled, not left running.
     */
    private fun fetchWithin(c: android.content.Context, home: Place, ms: Long): Boolean {
        val future = io.submit<Boolean> { runCatching { Weather.refresh(c, home) }.isSuccess }
        return try {
            future.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            future.cancel(true)
            if (e is InterruptedException) Thread.currentThread().interrupt()
            false
        }
    }

    override fun getType(uri: Uri) = "vnd.android.cursor.item/vnd.cerniera.sky"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "com.cerniera.cielo.sky"
        val URI: Uri by lazy { Uri.parse("content://$AUTHORITY/home") }
        val COLUMNS = arrayOf("name", "lat", "lon", "here", "fetched", "forecast")
        const val WIDGETS = "com.fergusonconsultancy.foldwidgets"
        const val SVEGLIA = "com.cerniera.sveglia"
        /** The only apps that may read the place and its forecast, by exact package name. */
        private val READERS = setOf(WIDGETS, SVEGLIA)
        fun reads(caller: String?) = caller in READERS
        /** How long a reader's "refresh" may wait for a fetch before it is given up. */
        const val TIMEOUT_MS = 15_000L
        private val io = java.util.concurrent.Executors.newFixedThreadPool(2)
        /** Fold Widgets' receiver for "Cielo's forecast moved". */
        const val MOVED = "com.cerniera.UNISONO"

        /** True when a copy fetched at [fetched] is older than [maxAge] at [now] (or has no time). */
        fun stale(fetched: Long, now: Long, maxAge: Long) = fetched <= 0L || now - fetched > maxAge

        /** Tells Fold Widgets and Cielo's own widget the home forecast changed. Quiet where there is neither. */
        fun tell(c: Context) {
            SkyWidget.refresh(c)
            runCatching { c.contentResolver.notifyChange(URI, null) }
            runCatching { c.sendBroadcast(Intent(MOVED).setPackage(WIDGETS)) }
        }
    }
}
