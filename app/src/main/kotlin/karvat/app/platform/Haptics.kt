package karvat.app.platform

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Tactile reminder helper using distinct VibrationEffect patterns per alert level.
 * Safely no-ops on devices without a vibrator.
 */
class Haptics(context: Context) {

    private val vibrator: Vibrator? = resolveVibrator(context.applicationContext)
    private val hasVibrator: Boolean = vibrator?.hasVibrator() == true

    /** Fires level-specific vibration: L1 double pulse, L2 triple pulse, L3 repeating alarm. */
    fun vibrateAlert(level: Int) {
        if (!hasVibrator) return
        val effect = when (level) {
            1 -> VibrationEffect.createWaveform(
                longArrayOf(0L, 140L, 100L, 140L),
                intArrayOf(0, 200, 0, 200),
                -1
            )
            2 -> VibrationEffect.createWaveform(
                longArrayOf(0L, 220L, 120L, 220L, 120L, 220L),
                intArrayOf(0, 230, 0, 230, 0, 230),
                -1
            )
            else -> VibrationEffect.createWaveform(
                longArrayOf(0L, 450L, 250L, 450L, 600L),
                intArrayOf(0, 255, 0, 255, 0),
                0
            )
        }
        safeVibrate(effect)
    }

    /** Fires one short confirmation pulse when a posture change is detected. */
    fun vibrateChangeDetected() {
        if (!hasVibrator) return
        safeVibrate(VibrationEffect.createOneShot(120L, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** Cancels any active (including repeating L3) vibration immediately. */
    fun stop() {
        if (!hasVibrator) return
        try {
            vibrator?.cancel()
        } catch (_: Throwable) {
        }
    }

    private fun safeVibrate(effect: VibrationEffect) {
        try {
            vibrator?.vibrate(effect)
        } catch (_: Throwable) {
        }
    }

    private fun resolveVibrator(appContext: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}
