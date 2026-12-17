package karvat.core.model

/** Single body keypoint returned by the pose detector. */
data class Landmark(
    val x: Float,
    val y: Float,
    val visibility: Float
) // normalized 0..1
