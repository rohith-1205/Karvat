package karvat.core.posture

import karvat.core.model.Posture

/** Classifier output pairing final [posture] + [confidence] with an optional left/right [suggestedSide]. */
data class ClassificationResult(
    val posture: Posture,
    val confidence: Float,
    val suggestedSide: Posture? = null
)

/** Classifier turning body-frame [Features] into a [Posture] label and confidence in [0..1]. */
interface PostureClassifier {
    val minConfidence: Float
        get() = PostureConfig.MIN_CONFIDENCE

    fun classify(f: Features, config: CameraConfig): Pair<Posture, Float>

    fun classifyWithSuggestion(f: Features, config: CameraConfig): ClassificationResult {
        val (posture, confidence) = classify(f, config)
        return ClassificationResult(posture, confidence, suggestedSide = null)
    }
}
