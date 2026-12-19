package karvat.core

/** Central thresholds and timing constants shared across Karvat modules. */
object Config {
    /** Milliseconds between camera pose samples in fast demo mode. */
    const val SAMPLE_MS_DEMO = 1000L

    /** Milliseconds between camera pose samples during normal bedside care. */
    const val SAMPLE_MS_CARE = 5000L

    /** Minimum held-out subjects required before allowing the LR v1 posture classifier. */
    const val MIN_LR_SUBJECTS = 4

    /** Minimum held-out left/right balanced accuracy required to report LEFT_SIDE/RIGHT_SIDE. */
    const val MIN_LEFT_RIGHT_BALANCED_ACC = 0.85f

    /** Milliseconds between automatic camera retries after busy or disconnected failures. */
    const val CAMERA_RETRY_MS = 10_000L

    /** Duration in milliseconds to pause pose inference when device thermal status is SEVERE+. */
    const val THERMAL_SEVERE_PAUSE_MS = 5 * 60_000L

    /** Milliseconds between perf_sample database writes and thermal governor checks. */
    const val PERF_SAMPLE_INTERVAL_MS = 60_000L

    /** Duration in milliseconds for each CPU and GPU phase during live camera benchmarking. */
    const val BENCHMARK_PHASE_MS = 60_000L

    /** Maximum milliseconds after a turn ends before a V3 detection trial is marked missed. */
    const val TRIAL_V3_DETECT_TIMEOUT_MS = 60_000L

    /** Duration in milliseconds of a V4 still-session false-prompt trial (20 minutes). */
    const val TRIAL_V4_DURATION_MS = 20 * 60_000L

    /** Lower clamp for LR v1 per-model confidence threshold. */
    const val LR_MIN_CONFIDENCE_FLOOR = 0.50f

    /** Upper clamp for LR v1 per-model confidence threshold. */
    const val LR_MIN_CONFIDENCE_CEIL = 0.95f
}
