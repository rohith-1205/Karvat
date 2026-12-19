package karvat.core.model

/** Single body keypoint returned by the pose detector. */
data class Landmark(
    val x: Float,
    val y: Float,
    val visibility: Float,
    val z: Float = 0f,
    /** MediaPipe presence score (defaults to [visibility] for legacy/synthetic poses). */
    val presence: Float = visibility
) { // normalized 0..1 for image poses; metres (hip-centred) for world poses
    /** Conservative joint score combining visibility and presence. */
    fun minVisibilityPresence(): Float = minOf(visibility, presence)
}
