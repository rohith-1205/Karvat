package karvat.core.posture

import karvat.core.model.Posture
import kotlin.math.abs

/**
 * Deterministic rule-based posture classifier (v0).
 * Always computes a best LEFT_SIDE/RIGHT_SIDE suggestion for side-lying poses even when
 * [CameraConfig.reportLeftRight] is false (and the classifier outputs [Posture.SIDE]).
 */
class RuleClassifier : PostureClassifier {

    override fun classify(f: Features, config: CameraConfig): Pair<Posture, Float> {
        val result = classifyWithSuggestion(f, config)
        return result.posture to result.confidence
    }

    override fun classifyWithSuggestion(f: Features, config: CameraConfig): ClassificationResult {
        val margin = abs(f.shoulderWidth - PostureConfig.SUPINE_SHOULDER_WIDTH)
        val baseConfidence = (MIN_CONF + margin / PostureConfig.CONFIDENCE_MARGIN_SCALE)
            .coerceIn(MIN_CONF, MAX_CONF)

        if (f.shoulderWidth >= PostureConfig.SUPINE_SHOULDER_WIDTH) {
            return ClassificationResult(
                posture = Posture.SUPINE,
                confidence = baseConfidence,
                suggestedSide = null
            )
        }

        val signedSide = f.noseOffset * config.sideSign
        val guessedSide = if (signedSide >= 0f) Posture.LEFT_SIDE else Posture.RIGHT_SIDE

        if (!config.reportLeftRight) {
            return ClassificationResult(
                posture = Posture.SIDE,
                confidence = baseConfidence,
                suggestedSide = guessedSide
            )
        }

        val noseFactor = (abs(f.noseOffset) / PostureConfig.SIDE_NOSE_OFFSET_FULL_CONFIDENCE)
            .coerceIn(0f, 1f)
        val sideConfidence = MIN_CONF + (baseConfidence - MIN_CONF) * noseFactor
        return ClassificationResult(
            posture = guessedSide,
            confidence = sideConfidence,
            suggestedSide = guessedSide
        )
    }

    private companion object {
        const val MIN_CONF = 0.5f
        const val MAX_CONF = 1.0f
    }
}
