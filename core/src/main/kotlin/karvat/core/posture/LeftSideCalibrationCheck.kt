package karvat.core.posture

import kotlin.math.abs
import kotlin.math.roundToInt

/** Result returned when the caregiver taps "Check left side" during calibration. */
data class LeftCheckResult(
    val accepted: Boolean,
    val suggestedSideSign: Int?,
    val message: String,
    val medoidDeg: Float?,
    val stdDeg: Float?
)

/**
 * Pure Kotlin acceptance gate for Calibration Step 4 ("Check left side").
 * Accepts ONLY steady side-lying evidence: >= 3 valid frames spanning >= 2 s (monotonic),
 * |medoid roll| >= 55° (same side-entry threshold as PostureStabilizer), and circular std-dev <= 15°.
 */
class LeftSideCalibrationCheck(
    private val minSamples: Int = PostureConfig.CALIBRATION_LEFT_MIN_SAMPLES,
    private val minDurationMs: Long = PostureConfig.CALIBRATION_LEFT_MIN_DURATION_MS,
    private val minRollDeg: Float = PostureConfig.CALIBRATION_LEFT_MIN_ROLL_DEG,
    private val lowRollDeg: Float = PostureConfig.CALIBRATION_LEFT_LOW_ROLL_DEG,
    private val maxStdDeg: Float = PostureConfig.CALIBRATION_LEFT_MAX_STD_DEG,
    private val maxStaleMs: Long = PostureConfig.STABILIZER_MAX_STALE_MS
) {
    private val samples = ArrayDeque<RollSample>()

    fun reset() {
        samples.clear()
    }

    /** Records one fresh 3D roll frame while the user is on the "Check left side" step. */
    fun offer(rollDeg: Float?, coreMinVisPres: Float, monotonicTimeMs: Long) {
        val newest = samples.lastOrNull()
        if (newest != null && monotonicTimeMs - newest.monotonicTimeMs > maxStaleMs) {
            samples.clear()
        }
        if (rollDeg == null || coreMinVisPres < PostureConfig.MIN_CORE_VIS_3D) {
            return
        }
        samples.addLast(RollSample(CircularStats.normalizeAngleDeg(rollDeg), monotonicTimeMs))
        // Keep only the recent window spanning at most maxStaleMs so old frames never pollute Check.
        while (samples.isNotEmpty() && monotonicTimeMs - samples.first().monotonicTimeMs > maxStaleMs) {
            samples.removeFirst()
        }
    }

    /** Evaluates whether the collected samples prove a steady left-side position. */
    fun evaluate(nowMonotonicMs: Long): LeftCheckResult {
        while (samples.isNotEmpty() && nowMonotonicMs - samples.first().monotonicTimeMs > maxStaleMs) {
            samples.removeFirst()
        }
        val angles = samples.map { it.rollDeg }
        val medoid = CircularStats.circularMedoidDeg(angles)
        val stdDeg = CircularStats.circularStdDevDeg(angles)

        if (medoid == null || stdDeg == null) {
            return LeftCheckResult(
                accepted = false,
                suggestedSideSign = null,
                message = "Lie on your LEFT side first",
                medoidDeg = null,
                stdDeg = null
            )
        }

        if (abs(medoid) < lowRollDeg) {
            return LeftCheckResult(
                accepted = false,
                suggestedSideSign = null,
                message = "Lie on your LEFT side first",
                medoidDeg = medoid,
                stdDeg = stdDeg
            )
        }

        val durationMs = samples.last().monotonicTimeMs - samples.first().monotonicTimeMs
        val enoughSamples = samples.size >= minSamples
        val enoughDuration = durationMs >= minDurationMs
        val steadyEnough = stdDeg <= maxStdDeg
        val farEnoughOnSide = abs(medoid) >= minRollDeg

        if (!enoughSamples || !enoughDuration || !steadyEnough || !farEnoughOnSide) {
            return LeftCheckResult(
                accepted = false,
                suggestedSideSign = null,
                message = "Lie on your LEFT side and hold still",
                medoidDeg = medoid,
                stdDeg = stdDeg
            )
        }

        val sideSign = if (medoid >= 0f) 1 else -1
        val signText = if (sideSign > 0) "+1" else "-1"
        return LeftCheckResult(
            accepted = true,
            suggestedSideSign = sideSign,
            message = "Side sign set ($signText) · steady at ${medoid.roundToInt()}°",
            medoidDeg = medoid,
            stdDeg = stdDeg
        )
    }
}
