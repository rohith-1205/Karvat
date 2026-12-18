package karvat.app.platform

import karvat.core.care.ThermalLevel
import kotlin.math.ceil

/** Minimal sample tuple needed for pure-JVM battery drain and percentile math. */
data class PerfSamplePoint(
    val tMs: Long,
    val batteryPct: Int,
    val isCharging: Boolean,
    val batteryTempC: Float,
    val thermalLevel: ThermalLevel
)

/** Outcome of computing battery drain in percentage points per hour (`pp/h`). */
sealed class DrainResult {
    data class Valid(val ppPerHour: Float) : DrainResult()
    data object ChargingNotValid : DrainResult()
    data object InsufficientData : DrainResult()

    fun displayText(): String = when (this) {
        is Valid -> String.format(java.util.Locale.US, "%.1f pp/h", ppPerHour)
        ChargingNotValid -> "Not valid — phone was charging"
        InsufficientData -> "-- pp/h"
    }
}

/** Pure performance and battery drain calculations testable without Android. */
object PerfAnalytics {

    private const val MIN_DRAIN_WINDOW_MS = 60_000L
    private const val MS_PER_HOUR = 3_600_000.0

    /**
     * Computes percentage points per hour (`pp/h`) strictly over samples with `isCharging == false`.
     * Returns [DrainResult.ChargingNotValid] if the phone charged during the window.
     */
    fun computeBatteryDrain(samples: List<PerfSamplePoint>): DrainResult {
        if (samples.any { it.isCharging }) {
            return DrainResult.ChargingNotValid
        }
        val ordered = samples.sortedBy { it.tMs }
        if (ordered.size < 2) {
            return DrainResult.InsufficientData
        }
        val first = ordered.first()
        val last = ordered.last()
        val elapsedMs = last.tMs - first.tMs
        if (elapsedMs < MIN_DRAIN_WINDOW_MS) {
            return DrainResult.InsufficientData
        }
        val dropPct = (first.batteryPct - last.batteryPct).toDouble()
        val hours = elapsedMs.toDouble() / MS_PER_HOUR
        return DrainResult.Valid((dropPct / hours).toFloat())
    }

    /** Computes nearest-rank integer percentile [pct] (e.g. 50 or 95) from non-empty [values]. */
    fun percentile(values: List<Int>, pct: Int): Int {
        if (values.isEmpty()) return 0
        val sorted = values.sorted()
        val rank = ceil((pct / 100.0) * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    /** Maps `PowerManager.THERMAL_STATUS_*` integer constants (API 29+) to [ThermalLevel]. */
    fun mapThermalStatus(apiStatus: Int): ThermalLevel = when (apiStatus) {
        0 -> ThermalLevel.NONE
        1 -> ThermalLevel.LIGHT
        2 -> ThermalLevel.MODERATE
        3 -> ThermalLevel.SEVERE
        4 -> ThermalLevel.CRITICAL
        5 -> ThermalLevel.EMERGENCY
        6 -> ThermalLevel.SHUTDOWN
        else -> ThermalLevel.UNKNOWN
    }
}
