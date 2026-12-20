package karvat.core.care

/**
 * Timing constants and temporal parameters for the care state machine.
 * Kept separate from Config.kt so care-engine constants stay self-contained.
 */
object CareConfig {
    /** Milliseconds in one minute. */
    const val MS_PER_MINUTE = 60_000L

    /** Stable posture hold required before signaling a change in demo mode (10 s). */
    const val HOLD_MS_DEMO = 10_000L

    /** Stable posture hold required before signaling a change in bedside care mode (60 s). */
    const val HOLD_MS_CARE = 60_000L

    /** Continuous unclear duration before emitting ViewLost in demo mode (20 s). */
    const val UNCLEAR_LIMIT_DEMO = 20_000L

    /** Continuous unclear duration before emitting ViewLost in bedside care mode (10 min). */
    const val UNCLEAR_LIMIT_CARE = 10 * MS_PER_MINUTE

    /** Timeout before an unanswered ChangeDetected reverts without resetting the clock (10 min). */
    const val CONFIRM_TIMEOUT = 10 * MS_PER_MINUTE

    /** Timeout before an unanswered ChangeDetected reverts in demo mode (60 s). */
    const val CONFIRM_TIMEOUT_DEMO = 60_000L

    /** Delay after dueAt before escalating to Level 2 alert in care mode (5 min). */
    const val ALERT_L2_AFTER = 5 * MS_PER_MINUTE

    /** Delay after dueAt before escalating to Level 2 alert in demo mode (10 s). */
    const val ALERT_L2_AFTER_DEMO = 10_000L

    /** Delay after dueAt before escalating to Level 3 alert in care mode (10 min). */
    const val ALERT_L3_AFTER = 10 * MS_PER_MINUTE

    /** Delay after dueAt before escalating to Level 3 alert in demo mode (20 s). */
    const val ALERT_L3_AFTER_DEMO = 20_000L

    /** Repeat interval for Level 3 alert until acknowledged in care mode (2 min). */
    const val L3_REPEAT = 2 * MS_PER_MINUTE

    /** Repeat interval for Level 3 alert until acknowledged in demo mode (10 s). */
    const val L3_REPEAT_DEMO = 10_000L

    /** Turning interval used when CarePlan.demoMode is enabled (30 s). */
    const val DEMO_INTERVAL = 30_000L

    /** Grace period after dueAt before recording MISSED in demo mode (60 s). */
    const val GRACE_DEMO_MS = 60_000L

    /** Cooldown before re-prompting the same rejected/timed-out posture in care mode (5 min). */
    const val SUPPRESS_SAME_POSTURE_CARE_MS = 5 * MS_PER_MINUTE

    /** Cooldown before re-prompting the same rejected/timed-out posture in demo mode (30 s). */
    const val SUPPRESS_SAME_POSTURE_DEMO_MS = 30_000L

    /** Number of recent valid observations held by the debouncer sliding window. */
    const val DEBOUNCE_WINDOW = 5

    /** Minimum agreeing observations in DEBOUNCE_WINDOW to form a posture candidate. */
    const val DEBOUNCE_QUORUM = 4

    /** Number of recent observations inspected by UnclearTracker. */
    const val UNCLEAR_WINDOW = 5

    /** Minimum invalid fraction in UNCLEAR_WINDOW treated as lost visibility. */
    const val UNCLEAR_RATIO = 0.6f

    /** Minimum observation confidence required for Automatic mode to reset the clock (0.85). */
    const val AUTO_CONFIRM_CONFIDENCE = 0.85f

    /** Legacy multiplier retained for compatibility; Automatic mode now resets at Stage 2 hold. */
    const val AUTO_CONFIRM_HOLD_MULTIPLIER = 1L

    /** Two-stage turn hold (Stage 2) required before counting a turn in demo mode (4 s). */
    const val TURN_HOLD_MS_DEMO = 4_000L

    /** Two-stage turn hold (Stage 2) required before counting a turn in care mode (15 s). */
    const val TURN_HOLD_MS_CARE = 15_000L

    /** Minimum confidence required to show Stage 1 "Turning… <side> seen" immediately (0.75). */
    const val TURN_SEEN_MIN_CONFIDENCE = 0.75f

    /** Faster debouncer sliding window used during two-stage burst turn detection. */
    const val DEBOUNCE_BURST_WINDOW = 4

    /** Faster debouncer quorum (3 of 4 valid observations) to surface TURN_SEEN quickly. */
    const val DEBOUNCE_BURST_QUORUM = 3

    /** Short snooze duration in bedside care mode (5 min). */
    const val SNOOZE_SHORT_CARE_MS = 5 * MS_PER_MINUTE

    /** Long snooze duration in bedside care mode (10 min). */
    const val SNOOZE_LONG_CARE_MS = 10 * MS_PER_MINUTE

    /** Short snooze duration in demo mode (10 s). */
    const val SNOOZE_SHORT_DEMO_MS = 10_000L

    /** Long snooze duration in demo mode (20 s). */
    const val SNOOZE_LONG_DEMO_MS = 20_000L

    /** Maximum number of snoozes allowed per overdue cycle. */
    const val SNOOZE_MAX_COUNT = 2

    /** Maximum cumulative snooze time allowed per overdue cycle in care mode (15 min). */
    const val SNOOZE_MAX_TOTAL_CARE_MS = 15 * MS_PER_MINUTE

    /** Maximum cumulative snooze time allowed per overdue cycle in demo mode (40 s). */
    const val SNOOZE_MAX_TOTAL_DEMO_MS = 40_000L

    fun snoozeShortMs(demoMode: Boolean): Long =
        if (demoMode) SNOOZE_SHORT_DEMO_MS else SNOOZE_SHORT_CARE_MS

    fun snoozeLongMs(demoMode: Boolean): Long =
        if (demoMode) SNOOZE_LONG_DEMO_MS else SNOOZE_LONG_CARE_MS

    fun snoozeMaxTotalMs(demoMode: Boolean): Long =
        if (demoMode) SNOOZE_MAX_TOTAL_DEMO_MS else SNOOZE_MAX_TOTAL_CARE_MS
}
