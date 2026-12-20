package karvat.core.posture

import karvat.core.model.Posture
import kotlin.math.abs

/**
 * Deterministic rule-based posture classifier.
 *
 * Uses "Rules v1 (3D)" signed roll angle when a calibrated [CameraConfig.supineNormalRef]
 * and usable 3D world landmarks are present. Falls back to the foreshortening-safe 2D rule
 * (perpendicular shoulder width) whenever world landmarks are missing or low visibility.
 *
 * Always computes a best LEFT_SIDE/RIGHT_SIDE suggestion for side-lying poses even when
 * [CameraConfig.reportLeftRight] is false (and the classifier outputs [Posture.SIDE]).
 */
class RuleClassifier : PostureClassifier {

    override fun classify(f: Features, config: CameraConfig): Pair<Posture, Float> {
        val result = classifyWithSuggestion(f, config)
        return result.posture to result.confidence
    }

    override fun classifyWithSuggestion(f: Features, config: CameraConfig): ClassificationResult {
        if (f.hasRoll && config.supineNormalRef != null) {
            return classify3dRoll(f, config)
        }
        return classify2dFallback(f, config)
    }

    private fun classify3dRoll(f: Features, config: CameraConfig): ClassificationResult {
        // When side roll references are recorded, share the exact same nearest-reference rule
        // used by PostureStabilizer so per-frame and smoothed labels always agree.
        if (config.hasAnySideRef()) {
            val decision = RollReferenceClassifier.classify(
                rollDeg = f.rollDeg,
                leftRefDeg = config.leftRollRefDeg,
                rightRefDeg = config.rightRollRefDeg,
                reportLeftRight = config.reportLeftRight
            )
            return ClassificationResult(
                posture = decision.posture,
                confidence = decision.confidence,
                suggestedSide = decision.suggestedSide
            )
        }

        val absRoll = abs(f.rollDeg)

        if (absRoll <= PostureConfig.ROLL_SUPINE_MAX_DEG) {
            val ratio = (absRoll / PostureConfig.ROLL_SUPINE_MAX_DEG).coerceIn(0f, 1f)
            val confidence = MAX_CONF - ratio * ROLL_CONF_DROP
            return ClassificationResult(
                posture = Posture.SUPINE,
                confidence = confidence,
                suggestedSide = null
            )
        }

        if (absRoll in PostureConfig.ROLL_SIDE_MIN_DEG..PostureConfig.ROLL_SIDE_MAX_DEG) {
            val signedRoll = f.rollDeg * config.sideSign
            val guessedSide = if (signedRoll >= 0f) Posture.LEFT_SIDE else Posture.RIGHT_SIDE
            val halfBand = PostureConfig.ROLL_SIDE_NOMINAL_DEG - PostureConfig.ROLL_SIDE_MIN_DEG
            val distFromNominal = abs(absRoll - PostureConfig.ROLL_SIDE_NOMINAL_DEG)
            val ratio = (distFromNominal / halfBand).coerceIn(0f, 1f)
            val confidence = MAX_CONF - ratio * ROLL_CONF_DROP

            return if (config.reportLeftRight) {
                ClassificationResult(posture = guessedSide, confidence = confidence, suggestedSide = guessedSide)
            } else {
                ClassificationResult(posture = Posture.SIDE, confidence = confidence, suggestedSide = guessedSide)
            }
        }

        // Intermediate transition angles (35..55 deg) or prone/inverted (>125 deg) stay UNCLEAR.
        return ClassificationResult(
            posture = Posture.UNCLEAR,
            confidence = 0f,
            suggestedSide = null
        )
    }

    private fun classify2dFallback(f: Features, config: CameraConfig): ClassificationResult {
        val widthMetric = f.perpShoulderWidth
        val margin = abs(widthMetric - PostureConfig.SUPINE_PERP_SHOULDER_WIDTH)
        val baseConfidence = (MIN_CONF + margin / PostureConfig.CONFIDENCE_MARGIN_SCALE)
            .coerceIn(MIN_CONF, MAX_CONF)

        if (widthMetric >= PostureConfig.SUPINE_PERP_SHOULDER_WIDTH) {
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
        // Drops confidence from 1.00 at the centre of each band to 0.75 at its boundary (> MIN_CONFIDENCE).
        const val ROLL_CONF_DROP = 0.25f
    }
}
