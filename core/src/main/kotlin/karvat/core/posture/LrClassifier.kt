package karvat.core.posture

import karvat.core.Config
import karvat.core.model.Posture
import kotlin.math.exp

/**
 * Multinomial logistic-regression [PostureClassifier] running entirely in pure Kotlin.
 * Standardizes body-frame features with exported `mean`/`scale`, computes `W*x + b`,
 * and applies softmax.
 */
class LrClassifier(private val model: LrModel) : PostureClassifier {

    override val minConfidence: Float = model.minConfidence.coerceIn(
        Config.LR_MIN_CONFIDENCE_FLOOR,
        Config.LR_MIN_CONFIDENCE_CEIL
    )

    override fun classify(f: Features, config: CameraConfig): Pair<Posture, Float> {
        val result = classifyWithSuggestion(f, config)
        return result.posture to result.confidence
    }

    override fun classifyWithSuggestion(f: Features, config: CameraConfig): ClassificationResult {
        val probs = probabilities(f, config)
        val pSupine = probs[Posture.SUPINE] ?: 0f
        val pLeft = probs[Posture.LEFT_SIDE] ?: 0f
        val pRight = probs[Posture.RIGHT_SIDE] ?: 0f
        val guessedSide = if (pLeft >= pRight) Posture.LEFT_SIDE else Posture.RIGHT_SIDE

        if (!config.reportLeftRight) {
            val pSide = pLeft + pRight
            return if (pSupine >= pSide) {
                ClassificationResult(Posture.SUPINE, pSupine, suggestedSide = null)
            } else {
                ClassificationResult(Posture.SIDE, pSide, suggestedSide = guessedSide)
            }
        }

        val best = probs.maxByOrNull { it.value } ?: return ClassificationResult(Posture.UNCLEAR, 0f, null)
        val suggested = if (best.key == Posture.LEFT_SIDE || best.key == Posture.RIGHT_SIDE) {
            best.key
        } else {
            null
        }
        return ClassificationResult(best.key, best.value, suggestedSide = suggested)
    }

    /** Returns per-class softmax probabilities for [f] aligned with [config.sideSign]. */
    fun probabilities(f: Features, config: CameraConfig): Map<Posture, Float> =
        probabilitiesFromRaw(f.toArray(), config.sideSign)

    /**
     * Computes per-class probabilities directly from a 12-element feature vector [rawFeatures].
     *
     * Side-sign alignment:
     * Features f3..f9 (`noseOffset`, `earVisDiff`, `eyeVisDiff`, `shoulderVisDiff`,
     * `hipVisDiff`, `shoulderOrder`, `hipOrder`) encode lateral sign relative to the camera's
     * mounting side. When the phone's calibrated `sideSign` is opposite to `model.trainedSideSign`
     * (i.e. camera sits on the opposite side of the bed), those 7 signed lateral features invert
     * sign, so we multiply them by -1 while keeping symmetric features (f1, f2, f10, f11, f12) fixed.
     */
    fun probabilitiesFromRaw(rawFeatures: FloatArray, cameraSideSign: Int): Map<Posture, Float> {
        require(rawFeatures.size == FEATURE_COUNT) {
            "Expected $FEATURE_COUNT features, got ${rawFeatures.size}"
        }
        val signFlip = if (cameraSideSign != model.trainedSideSign) -1.0 else 1.0

        val standardized = DoubleArray(FEATURE_COUNT) { idx ->
            val raw = rawFeatures[idx].toDouble()
            val aligned = if (idx in SIDE_SENSITIVE_INDICES) raw * signFlip else raw
            (aligned - model.mean[idx].toDouble()) / model.scale[idx].toDouble()
        }

        val logits = DoubleArray(model.classes.size) { c ->
            var acc = model.bias[c].toDouble()
            val row = model.weights[c]
            for (j in 0 until FEATURE_COUNT) {
                acc += row[j].toDouble() * standardized[j]
            }
            acc
        }

        val maxLogit = logits.maxOrNull() ?: 0.0
        val exps = DoubleArray(logits.size) { c -> exp(logits[c] - maxLogit) }
        val sumExps = exps.sum().coerceAtLeast(1e-12)

        val result = LinkedHashMap<Posture, Float>(model.classes.size)
        for (c in model.classes.indices) {
            result[model.classes[c]] = (exps[c] / sumExps).toFloat()
        }
        return result
    }

    private companion object {
        const val FEATURE_COUNT = 12
        // 0-based indices for f3..f9: noseOffset, ear/eye/shoulder/hip vis diffs, shoulder/hip order.
        val SIDE_SENSITIVE_INDICES = 2..8
    }
}
