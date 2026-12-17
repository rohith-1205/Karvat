package karvat.core.model

/** Raw pose-detector output for one sampled camera frame. */
data class PoseFrame(
    val timeMs: Long,
    val poses: List<List<Landmark>>,
    val inferenceMs: Int,
    val backend: String
)
