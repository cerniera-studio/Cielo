package com.fergusonconsultancy.cielo

import android.app.Activity
import android.os.Bundle
import android.util.Log
import kotlin.concurrent.thread

/** Temporary: what the phone's Geocoder says at known places */
class GeoProbe : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        thread {
            for (p in intent.getStringExtra("at")!!.split(";")) {
                val (n, la, lo) = p.split(",")
                val all = Geo.at(this, la.toDouble(), lo.toDouble(), 10, 15_000L)
                Log.i("GEOP", "## $n: ${all.size}")
                for (a in all) Log.i("GEOP", "$n | loc=${a.locality} sub=${a.subLocality} subAdm=${a.subAdminArea} adm=${a.adminArea} feat=${a.featureName} thr=${a.thoroughfare} pc=${a.postalCode} cc=${a.countryCode} | " +
                    (0..a.maxAddressLineIndex).joinToString(" / ") { a.getAddressLine(it) } + " | ${a.latitude},${a.longitude}")
            }
            Log.i("GEOP", "END")
        }
    }
}
