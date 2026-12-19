package karvat.core.posture

import karvat.core.model.Landmark
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** Simple 3D vector used for metric world-landmark torso orientation math. */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float
) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        x = y * other.z - z * other.y,
        y = z * other.x - x * other.z,
        z = x * other.y - y * other.x
    )

    fun length(): Float = sqrt(x * x + y * y + z * z)

    /** Returns a unit-length copy, or null when the vector is too short to normalize safely. */
    fun normalized(): Vec3? {
        val len = length()
        if (len < PostureConfig.WORLD_VECTOR_EPSILON) return null
        return Vec3(x / len, y / len, z / len)
    }
}

/**
 * Computes 3D chest-normal orientation and signed roll angle relative to a calibrated
 * supine reference normal using MediaPipe hip-centred world landmarks (metres).
 */
object TorsoOrientation {

    /** Returns the unit vector pointing from hip midpoint toward shoulder midpoint. */
    fun spineAxis(worldPose: List<Landmark>): Vec3? {
        if (worldPose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return null
        val leftShoulder = worldPose[PoseLandmarkIndex.LEFT_SHOULDER].toVec3()
        val rightShoulder = worldPose[PoseLandmarkIndex.RIGHT_SHOULDER].toVec3()
        val leftHip = worldPose[PoseLandmarkIndex.LEFT_HIP].toVec3()
        val rightHip = worldPose[PoseLandmarkIndex.RIGHT_HIP].toVec3()

        val midShoulders = (leftShoulder + rightShoulder) * 0.5f
        val midHips = (leftHip + rightHip) * 0.5f
        return (midShoulders - midHips).normalized()
    }

    /**
     * Returns the unit chest normal:
     * `normalize(cross(leftShoulder - rightShoulder, midShoulders - midHips))`.
     */
    fun chestNormal(worldPose: List<Landmark>): Vec3? {
        if (worldPose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return null
        val leftShoulder = worldPose[PoseLandmarkIndex.LEFT_SHOULDER].toVec3()
        val rightShoulder = worldPose[PoseLandmarkIndex.RIGHT_SHOULDER].toVec3()
        val leftHip = worldPose[PoseLandmarkIndex.LEFT_HIP].toVec3()
        val rightHip = worldPose[PoseLandmarkIndex.RIGHT_HIP].toVec3()

        val midShoulders = (leftShoulder + rightShoulder) * 0.5f
        val midHips = (leftHip + rightHip) * 0.5f
        val acrossShoulders = leftShoulder - rightShoulder
        val spine = midShoulders - midHips
        return acrossShoulders.cross(spine).normalized()
    }

    /**
     * Computes the signed roll angle in degrees (-180..180] from [supineNormalRef] to
     * [currentNormal] around [spineAxis].
     *
     * Projecting both normals perpendicular to [spineAxis] removes forward/back pitch
     * (such as raising the head of the bed) so only side-to-side rolling is measured.
     */
    fun rollDegrees(
        currentNormal: Vec3,
        supineNormalRef: Vec3,
        spineAxis: Vec3
    ): Float? {
        val unitSpine = spineAxis.normalized() ?: return null
        val refPerp = projectOntoPlane(supineNormalRef, unitSpine) ?: return null
        val curPerp = projectOntoPlane(currentNormal, unitSpine) ?: return null

        val sinComponent = unitSpine.dot(refPerp.cross(curPerp)).toDouble()
        val cosComponent = refPerp.dot(curPerp).toDouble()
        return (atan2(sinComponent, cosComponent) * RAD_TO_DEG).toFloat()
    }

    /** Convenience helper computing signed roll directly from a 3D world pose and supine reference. */
    fun rollDegrees(worldPose: List<Landmark>, supineNormalRef: Vec3): Float? {
        val normal = chestNormal(worldPose) ?: return null
        val spine = spineAxis(worldPose) ?: return null
        return rollDegrees(normal, supineNormalRef, spine)
    }

    /** Averages a list of chest-normal samples into one normalized reference vector. */
    fun averageNormals(normals: List<Vec3>): Vec3? {
        if (normals.isEmpty()) return null
        var sumX = 0f
        var sumY = 0f
        var sumZ = 0f
        for (n in normals) {
            sumX += n.x
            sumY += n.y
            sumZ += n.z
        }
        return Vec3(sumX, sumY, sumZ).normalized()
    }

    /**
     * Returns true when a world pose's spine points strongly upright (standing/sitting caregiver).
     *
     * In MediaPipe world coordinates, image-vertical is along Y, while depth along the bed
     * (foot-of-bed view) lies along Z and across-bed (side view) lies along X. A person lying
     * flat in bed has a much smaller |spine.y| than someone standing or sitting upright.
     */
    fun isUpright(
        worldPose: List<Landmark>,
        maxVerticalComponent: Float = PostureConfig.UPRIGHT_SPINE_Y_THRESHOLD
    ): Boolean {
        val spine = spineAxis(worldPose) ?: return false
        return abs(spine.y) >= maxVerticalComponent
    }

    /** Returns true when core world landmarks have enough visibility for 3D orientation. */
    fun hasUsableVisibility(worldPose: List<Landmark>): Boolean {
        if (worldPose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return false
        return PersonPicker.meanCoreVisibility(worldPose) >= PostureConfig.MIN_WORLD_CORE_VIS
    }

    /** Mean of min(visibility, presence) across left/right shoulders and left/right hips. */
    fun meanCoreMinVisPresence(worldPose: List<Landmark>): Float {
        if (worldPose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) return 0f
        val sum = worldPose[PoseLandmarkIndex.LEFT_SHOULDER].minVisibilityPresence() +
            worldPose[PoseLandmarkIndex.RIGHT_SHOULDER].minVisibilityPresence() +
            worldPose[PoseLandmarkIndex.LEFT_HIP].minVisibilityPresence() +
            worldPose[PoseLandmarkIndex.RIGHT_HIP].minVisibilityPresence()
        return sum / CORE_LANDMARK_COUNT
    }

    private fun projectOntoPlane(vector: Vec3, unitNormal: Vec3): Vec3? =
        (vector - unitNormal * vector.dot(unitNormal)).normalized()

    private fun Landmark.toVec3(): Vec3 = Vec3(x, y, z)

    private const val CORE_LANDMARK_COUNT = 4f
    private const val RAD_TO_DEG = 180.0 / PI
}
