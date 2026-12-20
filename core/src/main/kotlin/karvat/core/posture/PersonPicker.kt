package karvat.core.posture

import karvat.core.model.Landmark
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Selects the patient pose inside the calibrated bed ROI while rejecting standing or
 * passing caregivers.
 *
 * Scoring priority:
 * 1. Gate: >= 75% of shoulders+hips inside [bedQuad] (at least 3 of 4 core joints).
 * 2. Gate: lying check — with 3D world landmarks, reject upright spines (standing/sitting);
 *    when the bed quad has a clear long axis, require body axis alignment along it.
 * 3. Continuity: strongly favour the pose closest to [lastPatientHipMid].
 * 4. Visibility: used only as a tie-breaker so a bright bystander never steals tracking.
 */
object PersonPicker {

    /**
     * Returns the index of the best qualifying patient pose inside [poses], or null if no
     * pose passes the bed-quad and lying checks (never falls back to a caregiver).
     */
    fun pickIndex(
        poses: List<List<Landmark>>,
        bedQuad: BedQuad,
        worldPoses: List<List<Landmark>> = emptyList(),
        lastPatientHipMid: Point2D? = null
    ): Int? {
        var bestIndex: Int? = null
        var bestScore = Float.NEGATIVE_INFINITY

        for (index in poses.indices) {
            val pose = poses[index]
            if (pose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) continue

            val roiFraction = coreJointsInsideRoiFraction(pose, bedQuad)
            if (roiFraction < PostureConfig.MIN_CORE_JOINTS_IN_ROI) continue

            val worldPose = worldPoses.getOrNull(index)
            if (worldPose != null &&
                TorsoOrientation.hasUsableVisibility(worldPose) &&
                TorsoOrientation.isUpright(worldPose)
            ) {
                continue
            }

            val alignment = bedLongAxisAlignment(pose, bedQuad)
            if (alignment < PostureConfig.MIN_BED_AXIS_ALIGNMENT) continue

            val hipMid = hipMidpoint(pose)
            val continuity = if (lastPatientHipMid != null) {
                val dist = hypot(hipMid.x - lastPatientHipMid.x, hipMid.y - lastPatientHipMid.y)
                (1f - dist / PostureConfig.CONTINUITY_MAX_DIST).coerceIn(0f, 1f)
            } else {
                0f
            }
            val visibility = meanCoreVisibility(pose).coerceIn(0f, 1f)

            // Continuity dominates; visibility only breaks ties between equally good candidates.
            val score = continuity * WEIGHT_CONTINUITY +
                roiFraction * WEIGHT_ROI_FRACTION +
                alignment * WEIGHT_ALIGNMENT +
                visibility * WEIGHT_VISIBILITY

            if (score > bestScore) {
                bestScore = score
                bestIndex = index
            }
        }
        return bestIndex
    }

    /** Convenience overload returning the picked landmark list instead of its index. */
    fun pick(
        poses: List<List<Landmark>>,
        bedQuad: BedQuad,
        worldPoses: List<List<Landmark>> = emptyList(),
        lastPatientHipMid: Point2D? = null
    ): List<Landmark>? =
        pickIndex(poses, bedQuad, worldPoses, lastPatientHipMid)?.let { poses[it] }

    /** Computes the normalized hip midpoint of [pose]. */
    fun hipMidpoint(pose: List<Landmark>): Point2D {
        val leftHip = pose[PoseLandmarkIndex.LEFT_HIP]
        val rightHip = pose[PoseLandmarkIndex.RIGHT_HIP]
        return Point2D(
            x = (leftHip.x + rightHip.x) / 2f,
            y = (leftHip.y + rightHip.y) / 2f
        )
    }

    /** Fraction (0..1) of the 4 core joints (left/right shoulder & hip) inside [bedQuad]. */
    fun coreJointsInsideRoiFraction(pose: List<Landmark>, bedQuad: BedQuad): Float {
        if (pose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return 0f
        var inside = 0
        for (idx in CORE_JOINT_INDICES) {
            val lm = pose[idx]
            if (bedQuad.contains(lm.x, lm.y)) inside++
        }
        return inside / CORE_LANDMARK_COUNT
    }

    /**
     * Alignment score `|cos(angle)|` in [0..1] between the torso axis and the bed quad's long axis.
     * When the bed quad is nearly square (ambiguous long axis), returns 1.0 so we never falsely
     * reject a valid lying pose and rely on the 3D upright check instead.
     */
    fun bedLongAxisAlignment(pose: List<Landmark>, bedQuad: BedQuad): Float {
        val meanSide = bedQuad.meanSideLength()
        val meanEnd = bedQuad.meanEndLength()
        val hasClearLongAxis = meanSide >= meanEnd * CLEAR_ASPECT_RATIO ||
            meanEnd >= meanSide * CLEAR_ASPECT_RATIO
        if (!hasClearLongAxis) return 1f

        val axis = bedQuad.longAxis()
        val leftShoulder = pose[PoseLandmarkIndex.LEFT_SHOULDER]
        val rightShoulder = pose[PoseLandmarkIndex.RIGHT_SHOULDER]
        val leftHip = pose[PoseLandmarkIndex.LEFT_HIP]
        val rightHip = pose[PoseLandmarkIndex.RIGHT_HIP]
        val dx = ((leftShoulder.x + rightShoulder.x) - (leftHip.x + rightHip.x)) / 2f
        val dy = ((leftShoulder.y + rightShoulder.y) - (leftHip.y + rightHip.y)) / 2f
        val len = hypot(dx, dy)
        if (len < PostureConfig.TORSO_LEN_EPSILON) return 1f

        return abs((dx / len) * axis.x + (dy / len) * axis.y)
    }

    /** Mean visibility across left/right shoulders and left/right hips. */
    fun meanCoreVisibility(pose: List<Landmark>): Float {
        if (pose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return 0f
        val sum = pose[PoseLandmarkIndex.LEFT_SHOULDER].visibility +
            pose[PoseLandmarkIndex.RIGHT_SHOULDER].visibility +
            pose[PoseLandmarkIndex.LEFT_HIP].visibility +
            pose[PoseLandmarkIndex.RIGHT_HIP].visibility
        return sum / CORE_LANDMARK_COUNT
    }

    private val CORE_JOINT_INDICES = intArrayOf(
        PoseLandmarkIndex.LEFT_SHOULDER,
        PoseLandmarkIndex.RIGHT_SHOULDER,
        PoseLandmarkIndex.LEFT_HIP,
        PoseLandmarkIndex.RIGHT_HIP
    )
    private const val CORE_LANDMARK_COUNT = 4f
    private const val CLEAR_ASPECT_RATIO = 1.15f
    private const val WEIGHT_CONTINUITY = 1.0f
    private const val WEIGHT_ROI_FRACTION = 0.25f
    private const val WEIGHT_ALIGNMENT = 0.15f
    private const val WEIGHT_VISIBILITY = 0.05f
}
