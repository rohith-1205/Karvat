package karvat.core.posture

import karvat.core.model.Landmark
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Scale- and translation-invariant posture features extracted in the patient's body frame.
 * Origin = hip midpoint; +y axis = hip midpoint toward shoulder midpoint; distances divided by [torsoLen]
 * for legacy features f1..f12. Appended features f13..f15 add 3D roll and foreshortening-safe
 * perpendicular shoulder width.
 */
data class Features(
    val shoulderWidth: Float,
    val hipWidth: Float,
    val noseOffset: Float,
    val earVisDiff: Float,
    val eyeVisDiff: Float,
    val shoulderVisDiff: Float,
    val hipVisDiff: Float,
    val shoulderOrder: Float,
    val hipOrder: Float,
    val coreVis: Float,
    val faceVis: Float,
    val torsoAngleDeg: Float,
    val torsoLen: Float,
    /** f13: Signed 3D roll angle in degrees relative to the calibrated supine reference normal. */
    val rollDeg: Float = 0f,
    /** f14: Magnitude of 3D roll angle in degrees. */
    val absRollDeg: Float = 0f,
    /** f15: Shoulder width perpendicular to the body axis divided by a viewing-angle-stable scale. */
    val perpShoulderWidth: Float = shoulderWidth,
    /** True when [rollDeg] and [absRollDeg] were computed from valid 3D world landmarks + reference. */
    val hasRoll: Boolean = false,
    /** True when [TorsoOrientation.faceFront] negated a swapped shoulder-derived chest normal. */
    val normalFlipped: Boolean = false,
    /** Mean min(visibility, presence) of usable head landmarks used by the flip guard. */
    val headVisPres: Float = 0f
) {
    /** Returns the legacy 12 features f1..f12 in canonical order for backward compatibility. */
    fun toArray(): FloatArray = floatArrayOf(
        shoulderWidth,
        hipWidth,
        noseOffset,
        earVisDiff,
        eyeVisDiff,
        shoulderVisDiff,
        hipVisDiff,
        shoulderOrder,
        hipOrder,
        coreVis,
        faceVis,
        torsoAngleDeg
    )

    /** Returns all 15 features f1..f15 in canonical order for dataset export and 15-feature models. */
    fun toArray15(): FloatArray = floatArrayOf(
        shoulderWidth,
        hipWidth,
        noseOffset,
        earVisDiff,
        eyeVisDiff,
        shoulderVisDiff,
        hipVisDiff,
        shoulderOrder,
        hipOrder,
        coreVis,
        faceVis,
        torsoAngleDeg,
        rollDeg,
        absRollDeg,
        perpShoulderWidth
    )

    /** Returns either the 12-feature or 15-feature vector matching a model's expected length. */
    fun toArray(featureCount: Int): FloatArray = when (featureCount) {
        12 -> toArray()
        15 -> toArray15()
        else -> error("Unsupported feature count: $featureCount")
    }
}

/** Extracts body-frame posture [Features] from a single MediaPipe pose landmark list. */
object FeatureExtractor {

    /**
     * Computes [Features] for [pose] in a body-aligned frame normalized by torso length,
     * plus optional 3D roll features when [worldPose] and [supineNormalRef] are supplied.
     * Returns null if [pose] lacks required landmarks or if torso length is near zero.
     */
    fun extract(
        pose: List<Landmark>,
        worldPose: List<Landmark>? = null,
        supineNormalRef: Vec3? = null
    ): Features? {
        if (pose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return null

        val nose = pose[PoseLandmarkIndex.NOSE]
        val leftEye = pose[PoseLandmarkIndex.LEFT_EYE]
        val rightEye = pose[PoseLandmarkIndex.RIGHT_EYE]
        val leftEar = pose[PoseLandmarkIndex.LEFT_EAR]
        val rightEar = pose[PoseLandmarkIndex.RIGHT_EAR]
        val leftShoulder = pose[PoseLandmarkIndex.LEFT_SHOULDER]
        val rightShoulder = pose[PoseLandmarkIndex.RIGHT_SHOULDER]
        val leftHip = pose[PoseLandmarkIndex.LEFT_HIP]
        val rightHip = pose[PoseLandmarkIndex.RIGHT_HIP]

        val hipMidX = (leftHip.x + rightHip.x) / 2f
        val hipMidY = (leftHip.y + rightHip.y) / 2f
        val shoulderMidX = (leftShoulder.x + rightShoulder.x) / 2f
        val shoulderMidY = (leftShoulder.y + rightShoulder.y) / 2f

        val torsoDx = shoulderMidX - hipMidX
        val torsoDy = shoulderMidY - hipMidY
        val torsoLen = hypot(torsoDx, torsoDy)
        if (torsoLen < PostureConfig.TORSO_LEN_EPSILON) return null

        // Unit body y-axis points from hips toward shoulders; x-axis is rotated +90 deg in image space
        // so that an upright torso (uy = (0, -1)) has +x pointing right (ux = (1, 0)).
        val uyX = torsoDx / torsoLen
        val uyY = torsoDy / torsoLen
        val uxX = -uyY
        val uxY = uyX

        fun bodyX(landmark: Landmark): Float {
            val dx = landmark.x - hipMidX
            val dy = landmark.y - hipMidY
            return (dx * uxX + dy * uxY) / torsoLen
        }

        val rawShoulderDist = hypot(
            leftShoulder.x - rightShoulder.x,
            leftShoulder.y - rightShoulder.y
        )
        val rawHipDist = hypot(
            leftHip.x - rightHip.x,
            leftHip.y - rightHip.y
        )

        // Legacy f1/f2 kept unchanged so existing datasets and 12-feature models stay compatible.
        val shoulderWidth = rawShoulderDist / torsoLen
        val hipWidth = rawHipDist / torsoLen

        // Fixed 2D cue (f15): perpendicular width divided by max(torsoLen, rawShoulderDist).
        // Why: from the foot of the bed torsoLen foreshortens severely while stacked side-lying
        // shoulders still have a large 2D hypot(). Taking only the perpendicular component and
        // avoiding division by a shrunk torsoLen prevents side-lying poses from looking SUPINE.
        val rawPerpShoulder = abs(
            (leftShoulder.x - rightShoulder.x) * uxX + (leftShoulder.y - rightShoulder.y) * uxY
        )
        val stableScale = maxOf(torsoLen, rawShoulderDist, PostureConfig.TORSO_LEN_EPSILON)
        val perpShoulderWidth = rawPerpShoulder / stableScale

        val noseOffset = bodyX(nose)
        val earVisDiff = leftEar.visibility - rightEar.visibility
        val eyeVisDiff = leftEye.visibility - rightEye.visibility
        val shoulderVisDiff = leftShoulder.visibility - rightShoulder.visibility
        val hipVisDiff = leftHip.visibility - rightHip.visibility

        val shoulderOrder = bodyX(leftShoulder) - bodyX(rightShoulder)
        val hipOrder = bodyX(leftHip) - bodyX(rightHip)

        val coreVis = PersonPicker.meanCoreVisibility(pose)
        val faceVis = (nose.visibility + leftEye.visibility + rightEye.visibility) / FACE_LANDMARK_COUNT

        // Angle relative to vertical upward (0, -1) in the already-rotated frame.
        val torsoAngleDeg = (atan2(torsoDx.toDouble(), (-torsoDy).toDouble()) * RAD_TO_DEG).toFloat()

        // Optional 3D roll relative to the calibrated supine chest normal.
        val checkedRoll = if (
            worldPose != null &&
            supineNormalRef != null &&
            TorsoOrientation.hasUsableVisibility(worldPose)
        ) {
            TorsoOrientation.rollDegreesChecked(worldPose, supineNormalRef)
        } else {
            null
        }
        val computedRoll = checkedRoll?.rollDeg

        return Features(
            shoulderWidth = shoulderWidth,
            hipWidth = hipWidth,
            noseOffset = noseOffset,
            earVisDiff = earVisDiff,
            eyeVisDiff = eyeVisDiff,
            shoulderVisDiff = shoulderVisDiff,
            hipVisDiff = hipVisDiff,
            shoulderOrder = shoulderOrder,
            hipOrder = hipOrder,
            coreVis = coreVis,
            faceVis = faceVis,
            torsoAngleDeg = torsoAngleDeg,
            torsoLen = torsoLen,
            rollDeg = computedRoll ?: 0f,
            absRollDeg = computedRoll?.let(::abs) ?: 0f,
            perpShoulderWidth = perpShoulderWidth,
            hasRoll = computedRoll != null,
            normalFlipped = checkedRoll?.normalFlipped ?: false,
            headVisPres = checkedRoll?.headVisPres ?: 0f
        )
    }

    private const val FACE_LANDMARK_COUNT = 3f
    private const val RAD_TO_DEG = 180.0 / PI
}
