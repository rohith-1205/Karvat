package karvat.core.model

/** Deterministic posture classification produced from a PoseFrame. */
data class PostureObservation(
    val timeMs: Long,
    val posture: Posture,
    val confidence: Float,
    val quality: Quality,
    val inferenceMs: Int,
    val backend: String,
    val suggestedSide: Posture? = null
)
