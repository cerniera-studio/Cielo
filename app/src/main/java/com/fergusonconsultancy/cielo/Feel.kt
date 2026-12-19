package com.fergusonconsultancy.cielo

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The pull's feel: one small tap in the hand and one note, like a drop on glass, at the point where
 * letting go will refresh; and a lower, quieter note when the new forecast lands. Bellezza
 * Necessaria: nothing louder than the system's own touch sounds, silent whenever the phone is on
 * silent or vibrate, and each half can be turned off in Settings.
 */
class Feel(context: Context) {

    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val vibrator = runCatching { app.getSystemService(VibratorManager::class.java)?.defaultVibrator }.getOrNull()

    // G6 with a faint fifth above, then C6 a fifth below: the second answers the first
    private var armNote: AudioTrack? = null
    private var doneNote: AudioTrack? = null

    /** The pull has gone far enough: letting go now will refresh. */
    fun armed(haptics: Boolean, sound: Boolean) {
        if (haptics) tap()
        if (sound) play(armNote ?: track(note(1568.0, 0.20, 150)).also { armNote = it })
    }

    /** The forecast the pull asked for has arrived. Sound only: the hand already felt the pull. */
    fun landed(sound: Boolean) { if (sound) play(doneNote ?: track(note(1046.5, 0.12, 220)).also { doneNote = it }) }

    fun release() {
        runCatching { armNote?.release() }; armNote = null
        runCatching { doneNote?.release() }; doneNote = null
    }

    private fun tap() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        runCatching {
            val effect = if (v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f).compose()
            else VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            v.vibrate(effect)
        }
    }

    private fun play(t: AudioTrack?) {
        if (t == null) return
        // The phone on silent or vibrate means no sound from Cielo either
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.play()
        }
    }

    private fun note(hz: Double, level: Double, ms: Int): ShortArray {
        val rate = RATE
        val n = rate * ms / 1000
        return ShortArray(n) { i ->
            val t = i.toDouble() / rate
            val attack = min(1.0, t / 0.004)                       // 4 ms, no click at the start
            val decay = exp(-t / 0.055)                            // a short ring, like glass
            val tail = min(1.0, (n - i).toDouble() / (rate * 0.01)) // the last 10 ms fade to nothing
            val s = sin(2 * PI * hz * t) + 0.18 * sin(2 * PI * hz * 1.5 * t) * exp(-t / 0.025)
            (s / 1.18 * level * attack * decay * tail * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun track(pcm: ShortArray): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build().also { it.write(pcm, 0, pcm.size) }
    }.getOrNull()

    private companion object { const val RATE = 44_100 }
}

/**
 * Schiarita's edge, felt: rounder and lower than the hour's tick, like a drawer finding its stop.
 * Through the touch channel, so the phone's own touch-feedback strength applies.
 */
object Detent {
    fun soft(view: View) {
        fun fallback() { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
        val v = runCatching { view.context.getSystemService(VibratorManager::class.java)?.defaultVibrator }.getOrNull()
        if (v == null || !v.hasVibrator() || !v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD)) { fallback(); return }
        runCatching {
            val e = VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.35f).compose()
            if (Build.VERSION.SDK_INT >= 33) v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)) else v.vibrate(e)
        }.onFailure { fallback() }
    }
}
