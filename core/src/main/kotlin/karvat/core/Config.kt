package karvat.core

/** Central thresholds and timing constants shared across Karvat modules. */
object Config {
    /** Milliseconds between camera pose samples in fast demo mode. */
    const val SAMPLE_MS_DEMO = 1000L

    /** Milliseconds between camera pose samples during normal bedside care. */
    const val SAMPLE_MS_CARE = 5000L
}
