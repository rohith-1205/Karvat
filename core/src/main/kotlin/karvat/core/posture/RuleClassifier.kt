package karvat.core.posture

import karvat.core.model.Posture
import kotlin.math.abs

/**
 * Deterministic rule-based posture classifier (v0).
 *
 * Confidence formula:
 * - Shoulder-width margin: `base = clamp(0.5 + |f1 - SUPINE_SHOULDER_WIDTH| / CONFIDENCE_MARGIN_SCALE, 0.5, 1.0)`.
 *   At the decision boundary (`f1 == threshold`), confidence starts at 0.50; moving away by
 *   `CONFIDENCE_MARGIN_SCALE` (0.40) linearly ramps confidence up to 1.00.
 * - When reporting LEFT_SIDE / RIGHT_SIDE, side disambiguation depends on `|f3|` (noseOffset)
 *   being clearly away from the torso midline. We scale the margin above 0.5 by
 *   `noseFactor = clamp(|f3| / SIDE_NOSE_OFFSET_FULL_CONFIDENCE, 0.0, 1.0)`:
 *   `confidence = 0.5 + (base - 0.5) * noseFactor`.
 *   Thus narrow shoulders with a centered nose (`|f3| ~ 0`) drop near 0.50 and are caught by
 *   QualityGate as LOW_CONFIDENCE rather than guessing LEFT vs RIGHT.
 */
class RuleClassifier : PostureClassifier {

    override fun classify(f: Features, config: CameraConfig): Pair<Posture, Float> {
        val margin = abs(f.shoulderWidth - PostureConfig.SUPINE_SHOULDER_WIDTH)
        val baseConfidence = (MIN_CONF + margin / PostureConfig.CONFIDENCE_MARGIN_SCALE)
            .coerceIn(MIN_CONF, MAX_CONF)

        if (f.shoulderWidth >= PostureConfig.SUPINE_SHOULDER_WIDTH) {
            return Posture.SUPINE to baseConfidence
        }

        if (!config.reportLeftRight) {
            return Posture.SIDE to baseConfidence
        }

        val signedSide = f.noseOffset * config.sideSign
        val posture = if (signedSide >= 0f) Posture.LEFT_SIDE else Posture.RIGHT_SIDE

        val noseFactor = (abs(f.noseOffset) / PostureConfig.SIDE_NOSE_OFFSET_FULL_CONFIDENCE)
            .coerceIn(0f, 1f)
        val sideConfidence = MIN_CONF + (baseConfidence - MIN_CONF) * noseFactor
        return posture to sideConfidence
    }

    private companion object {
        const val MIN_CONF = 0.5f
        const val MAX_CONF = 1.0f
    }
}
