package karvat.core.posture

import kotlin.math.abs
import kotlin.math.roundToInt

/** Live progress snapshot emitted while recording a patient's LEFT or RIGHT reference in Step 4. */
data class SideRecordingProgress(
    val liveRollDeg: Float?,
    val isSteady: Boolean,
    val isBodyVisible: Boolean,
    val distinctSampleCount: Int,
    val elapsedMs: Long,
    val stdDeg: Float?,
    val accepted: Boolean,
    val savedRefDeg: Float? = null,
    val errorMessage: String? = null
)

/**
 * Pure-Kotlin recorder for Step 4 ("Record each position").
 * Deduplicates frames strictly by monotonic timestamp so repeated Compose recompositions never
 * inflate the captured frame count.
 */
class SidePositionRecorder(
    private val minSamples: Int = PostureConfig.CALIBRATION_SIDE_MIN_SAMPLES,
    private val minDurationMs: Long = PostureConfig.CALIBRATION_SIDE_MIN_DURATION_MS,
    private val maxStdDeg: Float = PostureConfig.CALIBRATION_SIDE_MAX_STD_DEG,
    private val minCoreVisPres: Float = PostureConfig.MIN_CORE_VIS_3D,
    private val minSideAngleDeg: Float = PostureConfig.REF_MIN_SIDE_ANGLE_DEG,
    private val minSeparationDeg: Float = PostureConfig.REF_MIN_SIDE_SEPARATION_DEG
) {
    private val samples = mutableListOf<RollSample>()
    private var lastTimestampMs: Long? = null
    private var lastBodyVisible = false
    private var lastLiveRollDeg: Float? = null

    fun reset() {
        samples.clear()
        lastTimestampMs = null
        lastBodyVisible = false
        lastLiveRollDeg = null
    }

    /**
     * Offers one frame; duplicate timestamps are ignored.
     * Pass [otherSideRefDeg] (if already recorded) to catch ambiguous LEFT/RIGHT angles.
     */
    fun offer(
        rollDeg: Float?,
        coreMinVisPres: Float,
        monotonicTimeMs: Long,
        otherSideRefDeg: Float? = null
    ): SideRecordingProgress {
        if (lastTimestampMs == monotonicTimeMs) {
            return snapshot(otherSideRefDeg = otherSideRefDeg, finalizeError = false)
        }
        lastTimestampMs = monotonicTimeMs
        lastLiveRollDeg = rollDeg
        lastBodyVisible = coreMinVisPres >= minCoreVisPres && rollDeg != null

        if (rollDeg != null && coreMinVisPres >= minCoreVisPres) {
            samples.add(RollSample(CircularStats.normalizeAngleDeg(rollDeg), monotonicTimeMs))
        }
        return snapshot(otherSideRefDeg = otherSideRefDeg, finalizeError = false)
    }

    /** Evaluates collected frames with plain-language actionable error messages. */
    fun evaluate(otherSideRefDeg: Float? = null): SideRecordingProgress =
        snapshot(otherSideRefDeg = otherSideRefDeg, finalizeError = true)

    private fun snapshot(otherSideRefDeg: Float?, finalizeError: Boolean): SideRecordingProgress {
        val angles = samples.map { it.rollDeg }
        val medoid = CircularStats.circularMedoidDeg(angles)
        val stdDeg = CircularStats.circularStdDevDeg(angles)
        val elapsedMs = if (samples.size >= 2) {
            (samples.last().monotonicTimeMs - samples.first().monotonicTimeMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val isSteady = stdDeg != null && stdDeg <= maxStdDeg
        val enoughFrames = samples.size >= minSamples
        val enoughTime = elapsedMs >= minDurationMs

        if (enoughFrames && enoughTime && isSteady && medoid != null) {
            if (abs(medoid) < minSideAngleDeg) {
                return SideRecordingProgress(
                    liveRollDeg = lastLiveRollDeg ?: medoid,
                    isSteady = isSteady,
                    isBodyVisible = lastBodyVisible,
                    distinctSampleCount = samples.size,
                    elapsedMs = elapsedMs,
                    stdDeg = stdDeg,
                    accepted = false,
                    errorMessage = MSG_NOT_TURNED_ENOUGH
                )
            }
            if (otherSideRefDeg != null && !areSidesDistinct(medoid, otherSideRefDeg, minSeparationDeg)) {
                return SideRecordingProgress(
                    liveRollDeg = lastLiveRollDeg ?: medoid,
                    isSteady = isSteady,
                    isBodyVisible = lastBodyVisible,
                    distinctSampleCount = samples.size,
                    elapsedMs = elapsedMs,
                    stdDeg = stdDeg,
                    accepted = false,
                    errorMessage = MSG_SIDES_TOO_SIMILAR
                )
            }
            return SideRecordingProgress(
                liveRollDeg = lastLiveRollDeg ?: medoid,
                isSteady = true,
                isBodyVisible = true,
                distinctSampleCount = samples.size,
                elapsedMs = elapsedMs,
                stdDeg = stdDeg,
                accepted = true,
                savedRefDeg = medoid,
                errorMessage = null
            )
        }

        val error = if (finalizeError) {
            when {
                samples.isEmpty() || !lastBodyVisible -> MSG_BODY_NOT_VISIBLE
                medoid != null && abs(medoid) < minSideAngleDeg -> MSG_NOT_TURNED_ENOUGH
                stdDeg != null && stdDeg > maxStdDeg -> MSG_KEEP_STILL
                else -> MSG_KEEP_STILL
            }
        } else {
            null
        }

        return SideRecordingProgress(
            liveRollDeg = lastLiveRollDeg ?: medoid,
            isSteady = isSteady,
            isBodyVisible = lastBodyVisible,
            distinctSampleCount = samples.size,
            elapsedMs = elapsedMs,
            stdDeg = stdDeg,
            accepted = false,
            errorMessage = error
        )
    }

    companion object {
        const val MSG_NOT_TURNED_ENOUGH = "Not turned enough — roll a little further"
        const val MSG_KEEP_STILL = "Keep still for 3 seconds"
        const val MSG_BODY_NOT_VISIBLE =
            "Camera can't see the shoulders and hips — move the phone higher or to the foot of the bed"
        const val MSG_SIDES_TOO_SIMILAR =
            "Left and right look the same to the camera — move the phone to the foot of the bed and record again"

        /**
         * Returns true when [leftRefDeg] and [rightRefDeg] are on opposite sides (opposite sign)
         * and separated by at least [minSeparationDeg] circularly.
         */
        fun areSidesDistinct(
            leftRefDeg: Float,
            rightRefDeg: Float,
            minSeparationDeg: Float = PostureConfig.REF_MIN_SIDE_SEPARATION_DEG
        ): Boolean {
            val oppositeSign = (leftRefDeg > 0f && rightRefDeg < 0f) || (leftRefDeg < 0f && rightRefDeg > 0f)
            if (!oppositeSign) return false
            return RollReferenceClassifier.circularDistanceDeg(leftRefDeg, rightRefDeg) >= minSeparationDeg
        }

        fun formatAngleLabel(sideName: String, angleDeg: Float): String =
            "$sideName: ${angleDeg.roundToInt()}°"
    }
}
