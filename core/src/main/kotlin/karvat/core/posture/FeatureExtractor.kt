package karvat.core.posture

import karvat.core.model.Landmark
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Scale- and translation-invariant posture features extracted in the patient's body frame.
 * Origin = hip midpoint; +y axis = hip midpoint toward shoulder midpoint; distances divided by [torsoLen].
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
    val torsoLen: Float
) {
    /** Returns the 12 features f1..f12 in canonical order for rule/ML classifiers and tuning. */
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
}

/** Extracts body-frame posture [Features] from a single MediaPipe pose landmark list. */
object FeatureExtractor {

    /**
     * Computes [Features] for [pose] in a body-aligned frame normalized by torso length.
     * Returns null if [pose] lacks required landmarks or if torso length is near zero.
     */
    fun extract(pose: List<Landmark>): Features? {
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

        val shoulderWidth = hypot(
            leftShoulder.x - rightShoulder.x,
            leftShoulder.y - rightShoulder.y
        ) / torsoLen
        val hipWidth = hypot(
            leftHip.x - rightHip.x,
            leftHip.y - rightHip.y
        ) / torsoLen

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
            torsoLen = torsoLen
        )
    }

    private const val FACE_LANDMARK_COUNT = 3f
    private const val RAD_TO_DEG = 180.0 / PI
}
