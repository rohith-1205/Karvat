package karvat.core.model

/** Single body keypoint returned by the pose detector. */
data class Landmark(
    val x: Float,
    val y: Float,
    val visibility: Float,
    val z: Float = 0f
) // normalized 0..1 for image poses; metres (hip-centred) for world poses
