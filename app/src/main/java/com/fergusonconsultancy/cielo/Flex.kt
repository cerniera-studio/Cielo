package com.fergusonconsultancy.cielo

import android.graphics.Rect
import android.graphics.RectF
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import kotlin.math.pow

/**
 * Flex mode (23 Dec 2026): the phone half open like a small laptop, the crease running across. The
 * upright half is for reading (the sky, the figure, the glance, the day's tiles); the flat half is
 * for the hand (the day's curve and the week). Nothing sits on the crease. Read from the real hinge,
 * never from the window's shape; flat, folded, or half open like a book, Cielo is as it always was.
 */
object Flex {
    /** Opening and closing pass through half open: only a phone held there for this long is in flex. */
    const val SETTLE = 450L

    /** Where the crease runs, in the window, when the phone stands half open across it; else null. */
    fun crease(info: WindowLayoutInfo): Rect? = info.displayFeatures.filterIsInstance<FoldingFeature>()
        .firstOrNull { it.state == FoldingFeature.State.HALF_OPENED && it.orientation == FoldingFeature.Orientation.HORIZONTAL }
        ?.let { Rect(it.bounds) }

    /**
     * Each half needs room for what it holds (dp): above, the header over two rows of tiles and their label
     * (54 + 32 + 2 x 100, and 20 clear of the crease), or the glance with both its extra lines; below, the
     * curve and seven days.
     */
    fun fits(width: Float, above: Float, below: Float) = width >= 600f && above >= 306f && below >= 335f

    /** Tiles to a row on the upright half: three where each still gets 115dp, as on the flat screen. */
    fun across(column: Float) = if (column >= 3 * 115f + 20f) 3 else 2

    /** A stepped falloff read at [d] (0 at the light's heart, 1 at its edge). */
    fun along(d: Float, at: FloatArray, value: FloatArray): Float {
        if (d <= at.first()) return value.first()
        for (i in 1 until at.size) if (d <= at[i]) return value[i - 1] + (value[i] - value[i - 1]) * (d - at[i - 1]) / (at[i] - at[i - 1])
        return value.last()
    }

    private fun light(c: Int): Double {
        fun ch(s: Int): Double { val v = ((c shr s) and 0xFF) / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    /** WCAG contrast between two opaque colours. */
    fun contrast(a: Int, b: Int): Double {
        val x = light(a); val y = light(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** Quiet print over the light: [quiet] where it reads at 4.5:1, brought towards [ink] only as far as it must be. */
    fun legible(quiet: Int, ink: Int, under: Int): Int {
        for (i in 0..10) { val c = mix(quiet, ink, i / 10f); if (contrast(c, under) >= 4.5) return c }
        return ink
    }

    /** [r] moved from the window to a view standing at ([x], [y]) in it. */
    fun inView(r: Rect, x: Int, y: Int) = RectF((r.left - x).toFloat(), (r.top - y).toFloat(), (r.right - x).toFloat(), (r.bottom - y).toFloat())
}
