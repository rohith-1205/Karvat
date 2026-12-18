package karvat.app.debug

import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.coroutines.delay

/** Lightweight audio cues for hands-free clip countdown and completion using ToneGenerator. */
class BeepHelper {
    private val generator: ToneGenerator? = try {
        ToneGenerator(AudioManager.STREAM_MUSIC, BEEP_VOLUME)
    } catch (_: Throwable) {
        null
    }

    fun playCountdownTick() {
        safeTone(ToneGenerator.TONE_PROP_BEEP, TICK_MS)
    }

    fun playStartBeep() {
        safeTone(ToneGenerator.TONE_PROP_ACK, START_MS)
    }

    suspend fun playEndDoubleBeep() {
        safeTone(ToneGenerator.TONE_PROP_BEEP, END_MS)
        delay(DOUBLE_GAP_MS)
        safeTone(ToneGenerator.TONE_PROP_BEEP, END_MS)
    }

    fun release() {
        try {
            generator?.release()
        } catch (_: Throwable) {
        }
    }

    private fun safeTone(toneType: Int, durationMs: Int) {
        try {
            generator?.startTone(toneType, durationMs)
        } catch (_: Throwable) {
        }
    }

    private companion object {
        const val BEEP_VOLUME = 85
        const val TICK_MS = 120
        const val START_MS = 250
        const val END_MS = 160
        const val DOUBLE_GAP_MS = 220L
    }
}
