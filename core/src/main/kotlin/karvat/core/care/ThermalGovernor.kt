package karvat.core.care

import karvat.core.Config

/** Cross-platform representation of Android's PowerManager thermal status (API 29+). */
enum class ThermalLevel(val label: String) {
    UNKNOWN("n/a"),
    NONE("NONE"),
    LIGHT("LIGHT"),
    MODERATE("MODERATE"),
    SEVERE("SEVERE"),
    CRITICAL("CRITICAL"),
    EMERGENCY("EMERGENCY"),
    SHUTDOWN("SHUTDOWN")
}

/** Action prescribed by [ThermalGovernor] for the current [ThermalLevel]. */
enum class ThermalActionKind {
    NORMAL_INTERVAL,
    DOUBLE_INTERVAL,
    PAUSE_INFERENCE
}

/** Resulting sampling / pause policy for camera inference. */
data class ThermalDecision(
    val action: ThermalActionKind,
    val sampleIntervalMs: Long,
    val pauseMs: Long?,
    val statusMessage: String?
)

/** Pure thermal throttling and overheat protection governor (no Android dependency). */
object ThermalGovernor {

    fun evaluate(level: ThermalLevel, baseSampleMs: Long): ThermalDecision = when (level) {
        ThermalLevel.MODERATE -> ThermalDecision(
            action = ThermalActionKind.DOUBLE_INTERVAL,
            sampleIntervalMs = baseSampleMs * 2L,
            pauseMs = null,
            statusMessage = "Thermal warm: 2x sample interval"
        )

        ThermalLevel.SEVERE,
        ThermalLevel.CRITICAL,
        ThermalLevel.EMERGENCY,
        ThermalLevel.SHUTDOWN -> ThermalDecision(
            action = ThermalActionKind.PAUSE_INFERENCE,
            sampleIntervalMs = baseSampleMs,
            pauseMs = Config.THERMAL_SEVERE_PAUSE_MS,
            statusMessage = "Paused: phone hot"
        )

        ThermalLevel.UNKNOWN,
        ThermalLevel.NONE,
        ThermalLevel.LIGHT -> ThermalDecision(
            action = ThermalActionKind.NORMAL_INTERVAL,
            sampleIntervalMs = baseSampleMs,
            pauseMs = null,
            statusMessage = null
        )
    }
}
