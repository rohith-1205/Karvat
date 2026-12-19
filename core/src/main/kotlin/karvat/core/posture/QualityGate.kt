package karvat.core.posture

import karvat.core.model.Quality

/** Deterministic quality checks run before and after posture classification. */
object QualityGate {

    /** Evaluates pose visibility and apparent size before running the classifier. */
    fun checkPreClassification(features: Features?): Quality {
        if (features == null) return Quality.NO_PERSON
        if (features.coreVis < PostureConfig.MIN_CORE_VIS) return Quality.LOW_VISIBILITY
        if (features.torsoLen < PostureConfig.MIN_TORSO_LEN) return Quality.TOO_SMALL
        return Quality.OK
    }

    /** Rejects low-confidence classifications so unclear views never trigger a false turn. */
    fun checkPostClassification(
        confidence: Float,
        minConfidence: Float = PostureConfig.MIN_CONFIDENCE
    ): Quality {
        return if (confidence < minConfidence) {
            Quality.LOW_CONFIDENCE
        } else {
            Quality.OK
        }
    }
}
