package karvat.core.posture

import karvat.core.Config

/** Evaluation metadata exported inside `posture_lr.json` by `ml/train_eval.py`. */
data class LrModelMeta(
    val method: String = "",
    val nSubjects: Int = 0,
    val nRows: Int = 0,
    val lrMacroF1: Float = 0f,
    val rulesMacroF1: Float = 0f,
    val lrBalancedAccLr: Float = 0f,
    val reportLeftRight: Boolean = false,
    val comparison: String = "",
    val synthetic: Boolean = false,
    val modelVersion: String = "",
    val isValid: Boolean = true,
    val featureNames: List<String> = emptyList()
)

/** Policy verdict determining whether LR v1 may run and whether left/right may be reported. */
data class ModelDecision(
    val allowLr: Boolean,
    val reportLeftRight: Boolean,
    val reason: String
)

/**
 * Single authoritative policy shared by the live app and release validation.
 * Refuses missing, malformed, synthetic, non-LOSO, under-sampled, or non-improving models.
 */
object ModelPolicy {

    const val REQUIRED_METHOD = "LOSO"

    fun evaluate(meta: LrModelMeta?): ModelDecision {
        if (meta == null) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "No trained model yet"
            )
        }
        if (!meta.isValid) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "Invalid model JSON"
            )
        }
        if (meta.synthetic) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "Synthetic model refused"
            )
        }
        if (meta.featureNames.isNotEmpty() && meta.featureNames !in LrModel.SUPPORTED_FEATURE_SETS) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "Model features don't match app"
            )
        }
        if (meta.method != REQUIRED_METHOD) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "Evaluation method must be $REQUIRED_METHOD"
            )
        }
        if (meta.nSubjects < Config.MIN_LR_SUBJECTS) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "Only ${meta.nSubjects} people — need at least ${Config.MIN_LR_SUBJECTS}"
            )
        }
        if (meta.lrMacroF1 < meta.rulesMacroF1) {
            return ModelDecision(
                allowLr = false,
                reportLeftRight = false,
                reason = "LR did not beat Rules v0"
            )
        }

        val canReportLeftRight = meta.lrBalancedAccLr >= Config.MIN_LEFT_RIGHT_BALANCED_ACC
        val reason = if (canReportLeftRight) {
            "Validated on ${meta.nSubjects} people ($REQUIRED_METHOD)"
        } else {
            "Left/right below 0.85 — using SIDE"
        }
        return ModelDecision(
            allowLr = true,
            reportLeftRight = canReportLeftRight,
            reason = reason
        )
    }
}
