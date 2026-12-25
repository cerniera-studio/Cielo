package com.fergusonconsultancy.cielo

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Cielo shares its next rain with the family (Fluido, 18 Nov 2026). Senso, in the Kit, reads
 * `content://com.cerniera.cielo.rain/next`: one row with `starts_at` (epoch ms), `chance` (0 to 1)
 * and `mm`. No row means no rain in sight in the next twelve hours, or nothing fresh to say.
 *
 * Only times and chances leave Cielo here, never the place (the place goes only to Fold Widgets
 * and Sveglia, through [Unisono]). The forecast is the home place: "Your
 * location" when it is set, otherwise the first place. Settings → Share rain turns it off.
 * Read only; it never fetches (that is [RainJob]'s work), so a query is instant.
 *
 * Only Cerniera's own apps may read it ([allowed]); any other caller gets an empty cursor. Each
 * Cerniera app has its own signing key, so a signature-level permission would lock the family out
 * too (21 Dec 2026): the caller's package is checked instead, as Unisono and Partenza do.
 */
class RainProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        context?.let { Store.settle(it); if (RainJob.wanted(it)) RainJob.schedule(it) }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val out = MatrixCursor(COLUMNS)
        val c = context ?: return out
        out.setNotificationUri(c.contentResolver, URI)
        if (!allowed(callingPackage)) return out
        next(c, System.currentTimeMillis())?.let { (at, chance, mm) -> out.addRow(arrayOf<Any>(at, chance, mm)) }
        return out
    }

    override fun getType(uri: Uri) = "vnd.android.cursor.item/vnd.cerniera.rain"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "com.cerniera.cielo.rain"
        val URI: Uri by lazy { Uri.parse("content://$AUTHORITY/next") }
        val COLUMNS = arrayOf("starts_at", "chance", "mm")
        /** A forecast older than this says nothing (better silent than wrong). */
        const val FRESH = 6 * 3_600_000L

        /** The family's package names: Cielo itself and every Cerniera app that reads the rain through Senso. */
        private val FAMILY = listOf("com.fergusonconsultancy.", "com.cerniera.")
        fun allowed(caller: String?) = caller != null && FAMILY.any { caller.startsWith(it) }

        /** The home place, or null until Cielo has been told where to look (Esordio). */
        fun home(c: Context): Place? = Store.places(c).let { ps -> ps.firstOrNull { it.here } ?: ps.firstOrNull() }

        /** The next rain from the home place's cached forecast: (starts_at, chance, mm), or null. */
        fun next(c: Context, now: Long): Triple<Long, Float, Float>? {
            if (!with(Store) { c.shareRain }) return null
            val f = Weather.cached(c, home(c) ?: return null) ?: return null
            if (now - f.fetched > FRESH) return null
            val n = Today.next(f, f.hourAt(now)) ?: return null
            val at = f.epoch(n.hour).takeIf { it > 0 } ?: return null
            return Triple(at, n.chance / 100f, n.mm.toFloat())
        }
    }
}

/**
 * Keeps the home place's forecast fresh while Cielo is closed, so the rain Senso reads is never
 * stale, and Cielo's widget never old: once an hour, only with a network, and the phone decides exactly
 * when (battery first).
 */
class RainJob : JobService() {
    private val io = Executors.newSingleThreadExecutor()
    /** The fetch in flight, so the phone can stop it when it ends the job (doze, network lost). */
    @Volatile private var task: Future<*>? = null

    override fun onStartJob(p: JobParameters): Boolean {
        // Nobody reads it any more: the booking goes, so the phone stops being woken for nothing
        if (!wanted(this)) { cancel(this); return false }
        if (io.isShutdown) return false
        val home = RainProvider.home(this) ?: return false
        task = io.submit {
            val ok = runCatching { Weather.refresh(this, home) }.isSuccess
            if (!Thread.currentThread().isInterrupted) jobFinished(p, !ok)
        }
        return true
    }

    /** The phone ended the job early: stop the fetch, and ask for it again later. */
    override fun onStopJob(p: JobParameters): Boolean {
        task?.cancel(true); task = null
        return true
    }

    override fun onDestroy() {
        task?.cancel(true); task = null
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val ID = 4107
        private const val ONCE = 4108
        /** The widget asks for a fresh forecast when Cielo's copy is older than this. */
        private const val OLD = 45 * 60_000L

        /** Someone is reading the forecast while Cielo is closed: the family's rain, or Cielo's own widget. */
        fun wanted(c: Context) = with(Store) { c.shareRain } || SkyWidget.any(c)

        /** The widget was drawn: if the forecast behind it is old, one fetch as soon as there is a network, and the hourly one booked. */
        fun keep(c: Context) = runCatching {
            schedule(c)
            val home = RainProvider.home(c) ?: return@runCatching
            if (!Unisono.stale(Weather.cached(c, home)?.fetched ?: 0L, System.currentTimeMillis(), OLD)) return@runCatching
            val js = c.getSystemService(JobScheduler::class.java) ?: return@runCatching
            if (js.getPendingJob(ONCE) != null) return@runCatching
            js.schedule(JobInfo.Builder(ONCE, ComponentName(c, RainJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
        }

        fun schedule(c: Context) = runCatching {
            val js = c.getSystemService(JobScheduler::class.java) ?: return@runCatching
            if (js.getPendingJob(ID) != null) return@runCatching
            js.schedule(JobInfo.Builder(ID, ComponentName(c, RainJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(60 * 60_000L, 20 * 60_000L)
                .setPersisted(true)
                .build())
        }

        fun cancel(c: Context) = runCatching { c.getSystemService(JobScheduler::class.java)?.run { cancel(ID); cancel(ONCE) } }
    }
}
