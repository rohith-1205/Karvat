package karvat.app.debug

/** One row in the debug validation trials CSV. */
data class TrialRow(
    val trialType: String,
    val trialNo: Int,
    val operatorTime: Long?,
    val detectedTime: Long?,
    val latencyMs: Long?,
    val viewLostFired: Boolean?,
    val clockReset: Boolean?,
    val notes: String
) {
    fun toCsvLine(): String = listOf(
        trialType,
        trialNo.toString(),
        operatorTime?.toString() ?: "",
        detectedTime?.toString() ?: "",
        latencyMs?.toString() ?: "",
        viewLostFired?.toString() ?: "",
        clockReset?.toString() ?: "",
        escapeCsv(notes)
    ).joinToString(",")

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\n", " ").replace("\r", " ")
        return if (clean.contains(',') || clean.contains('"')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }
}

/** Pure latency and fail-safe calculations for validation trials, testable on JVM. */
object TrialMetrics {

    const val V3_TARGET_COUNT = 20

    fun computeV3LatencyMs(operatorTimeMs: Long, detectedTimeMs: Long): Long? {
        if (detectedTimeMs < operatorTimeMs) return null
        return detectedTimeMs - operatorTimeMs
    }

    fun isV3TimedOut(operatorTimeMs: Long, nowMs: Long, timeoutMs: Long): Boolean =
        nowMs - operatorTimeMs >= timeoutMs

    fun didClockReset(baselineLastConfirmedAt: Long, currentLastConfirmedAt: Long): Boolean =
        currentLastConfirmedAt != baselineLastConfirmedAt
}
