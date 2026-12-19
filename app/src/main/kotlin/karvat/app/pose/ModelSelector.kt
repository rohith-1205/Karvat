package karvat.app.pose

import karvat.core.posture.LrClassifier
import karvat.core.posture.LrModelMeta
import karvat.core.posture.ModelPolicy
import karvat.core.posture.PostureClassifier
import karvat.core.posture.RuleClassifier

/** Active classifier selection resolved by [ModelSelector]. */
data class SelectedModel(
    val choice: PostureModelChoice,
    val classifier: PostureClassifier,
    val reportLeftRight: Boolean,
    val reason: String,
    val isExperimental: Boolean,
    val meta: LrModelMeta?,
    val allowLrByPolicy: Boolean
)

/**
 * Resolves the live posture classifier from [LoadedLrModelState] and user Settings using [ModelPolicy].
 * Release builds strictly obey [ModelPolicy]; debug builds may force a valid non-synthetic LR model
 * for testing, marked [SelectedModel.isExperimental].
 */
object ModelSelector {

    fun select(
        loaded: LoadedLrModelState,
        requestedChoice: PostureModelChoice?,
        forceLrInDebug: Boolean,
        isDebugBuild: Boolean
    ): SelectedModel {
        val decision = ModelPolicy.evaluate(loaded.meta)
        val model = loaded.model

        if (isDebugBuild && forceLrInDebug && model != null && !decision.allowLr) {
            return SelectedModel(
                choice = PostureModelChoice.LR_V1,
                classifier = LrClassifier(model),
                reportLeftRight = model.reportLeftRight,
                reason = "${decision.reason} · forced in debug",
                isExperimental = true,
                meta = loaded.meta,
                allowLrByPolicy = false
            )
        }

        if (decision.allowLr && model != null && requestedChoice != PostureModelChoice.RULES_V0) {
            return SelectedModel(
                choice = PostureModelChoice.LR_V1,
                classifier = LrClassifier(model),
                reportLeftRight = decision.reportLeftRight,
                reason = decision.reason,
                isExperimental = false,
                meta = loaded.meta,
                allowLrByPolicy = true
            )
        }

        val reason = if (decision.allowLr && requestedChoice == PostureModelChoice.RULES_V0) {
            "Rules v0 selected in Settings"
        } else {
            decision.reason
        }
        return SelectedModel(
            choice = PostureModelChoice.RULES_V0,
            classifier = RuleClassifier(),
            reportLeftRight = false,
            reason = reason,
            isExperimental = false,
            meta = loaded.meta,
            allowLrByPolicy = decision.allowLr
        )
    }
}
