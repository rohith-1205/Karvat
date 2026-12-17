package karvat.core.posture

import karvat.core.model.Landmark

/** Selects the patient pose inside the calibrated bed ROI. */
object PersonPicker {

    /**
     * Returns the pose whose hip midpoint lies inside [bedRoi].
     * If multiple poses match, picks the one with the highest mean visibility of shoulders and hips.
     * Returns null if no valid pose lies inside [bedRoi].
     */
    fun pick(poses: List<List<Landmark>>, bedRoi: BedRoi): List<Landmark>? {
        return poses
            .filter { pose ->
                if (pose.size < PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS) {
                    false
                } else {
                    val leftHip = pose[PoseLandmarkIndex.LEFT_HIP]
                    val rightHip = pose[PoseLandmarkIndex.RIGHT_HIP]
                    val hipMidX = (leftHip.x + rightHip.x) / 2f
                    val hipMidY = (leftHip.y + rightHip.y) / 2f
                    bedRoi.contains(hipMidX, hipMidY)
                }
            }
            .maxByOrNull { pose -> meanCoreVisibility(pose) }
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

    private const val CORE_LANDMARK_COUNT = 4f
}
