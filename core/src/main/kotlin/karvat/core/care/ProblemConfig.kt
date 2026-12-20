package karvat.core.care

/** Thresholds, timings, and repeat intervals for [ProblemMonitor]. */
object ProblemConfig {
    /** Linear acceleration variance (m/s^2)^2 above which the phone is considered moving strongly. */
    const val CARRIED_ACCEL_VARIANCE_THRESHOLD = 1.5f

    /** Minimum continuous strong movement (ms) before the phone is treated as carried. */
    const val CARRIED_HOLD_MS = 3_000L

    /** Short bumps strictly shorter than this duration (ms) are ignored. */
    const val BUMP_IGNORE_MAX_MS = 2_000L

    /** Stillness required after carrying (ms) before comparing camera/gravity against calibration. */
    const val STILL_AFTER_CARRY_MS = 3_000L

    /** Tilt angle change (deg) below which movement is ignored. */
    const val TILT_IGNORE_DEG = 12f

    /** Tilt angle change (deg) without carrying above which recalibration is required immediately. */
    const val TILT_RECALIBRATE_DEG = 25f

    /** Duration (ms) a 12-25 deg tilt without carrying must persist before raising a soft warning. */
    const val TILT_SOFT_HOLD_MS = 10_000L

    /** Normalized frame-width shift in patient torso center that flags a moved phone after carry. */
    const val TORSO_SHIFT_FRACTION = 0.20f

    /** Duration (ms) a visible person may remain outside the bed area before flagging PHONE_MOVED. */
    const val OUTSIDE_BED_PERSON_VISIBLE_MS = 30_000L

    /** Mean grey luminance (0..255) below which a frame is considered covered or too dark. */
    const val DARK_MEAN_THRESHOLD = 20f

    /** Luminance standard deviation (0..255) below which a frame is considered flat/covered. */
    const val FLAT_STD_THRESHOLD = 8f

    /** Duration (ms) of dark or flat frames before raising CAMERA_BLOCKED_DARK. */
    const val BLOCKED_DARK_HOLD_MS = 5_000L

    /** Duration (ms) a non-dark obstruction/empty bed persists in care mode before alerting. */
    const val BLOCKED_PERSON_HOLD_CARE_MS = 20_000L

    /** Duration (ms) a non-dark obstruction/empty bed persists in demo mode before alerting. */
    const val BLOCKED_PERSON_HOLD_DEMO_MS = 10_000L

    /** Repeat interval (ms) for camera blocked voice + notification alerts until cleared. */
    const val BLOCKED_REPEAT_MS = 2 * 60_000L

    /** Battery percentage at or below which a low-battery alert fires when not charging. */
    const val BATTERY_LOW_PCT = 20

    /** Battery percentage at or below which an urgent battery alert fires when not charging. */
    const val BATTERY_URGENT_PCT = 10

    /** Repeat interval (ms) for urgent battery alerts while not charging. */
    const val BATTERY_URGENT_REPEAT_MS = 10 * 60_000L

    /** Battery temperature (C) at or above which TOO_HOT fires. */
    const val HOT_BATTERY_TEMP_C = 42.0f

    /** Battery temperature (C) below which TOO_HOT clears (hysteresis). */
    const val HOT_BATTERY_TEMP_CLEAR_C = 40.5f

    /** Repeat interval (ms) for overheating alerts while still hot. */
    const val HOT_REPEAT_MS = 5 * 60_000L

    /** Repeat interval (ms) for phone moved / recalibrate reminders. */
    const val PHONE_MOVED_REPEAT_MS = 5 * 60_000L

    /** Repeat interval (ms) for soft phone tilted reminders. */
    const val PHONE_TILTED_REPEAT_MS = 5 * 60_000L

    /** Minimum sampling interval (ms) used when thermal status is CRITICAL+. */
    const val THERMAL_CRITICAL_MIN_SAMPLE_MS = 30_000L
}
