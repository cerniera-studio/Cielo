package com.fergusonconsultancy.cielo

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The phone's Geocoder, asked for the addresses at a point. On Android 13 and later it uses the
 * listener form, and waits at most [timeoutMs]: the old blocking call could hold Cielo's one worker
 * thread for as long as the network took, stalling every forecast behind it. Below 13 only the
 * blocking form exists. Network work, always called off the main thread; empty on any failure.
 */
object Geo {
    const val TIMEOUT_MS = 5_000L

    fun at(c: Context, lat: Double, lon: Double, max: Int, timeoutMs: Long = TIMEOUT_MS): List<Address> = runCatching {
        if (!Geocoder.isPresent()) return emptyList()
        val g = Geocoder(c, Locale.UK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val found = AtomicReference<List<Address>>(emptyList())
            val done = CountDownLatch(1)
            g.getFromLocation(lat, lon, max, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<Address>) { found.set(addresses.toList()); done.countDown() }
                override fun onError(message: String?) { done.countDown() }
            })
            // A late answer after the timeout lands in [found] and is simply never read
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
            found.get()
        } else {
            @Suppress("DEPRECATION")
            g.getFromLocation(lat, lon, max).orEmpty()
        }
    }.getOrDefault(emptyList())
}
