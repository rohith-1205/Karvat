package karvat.app.pose

import android.content.Context
import karvat.core.posture.LrClassifier
import karvat.core.posture.LrModel
import karvat.core.posture.LrModelMeta
import karvat.core.posture.ModelDecision
import karvat.core.posture.ModelPolicy
import karvat.core.posture.PostureClassifier
import karvat.core.posture.RuleClassifier
import karvat.core.posture.SyntheticModelException
import java.io.FileNotFoundException

/** User-selectable posture classifier in Settings. */
enum class PostureModelChoice(val label: String) {
    RULES_V0("Rules v0"),
    LR_V1("LR v1")
}

/** Result of loading `assets/posture_lr.json` and evaluating it with [ModelPolicy]. */
data class LoadedLrModelState(
    val model: LrModel?,
    val meta: LrModelMeta? = null,
    val decision: ModelDecision = ModelPolicy.evaluate(meta),
    val warningMessage: String? = null,
    val defaultChoice: PostureModelChoice = PostureModelChoice.RULES_V0
)

/**
 * Loads `posture_lr.json` from Android assets and delegates validation to [ModelPolicy].
 * Missing, malformed, `"synthetic": true`, or policy-failing models default safely to [RuleClassifier].
 */
object PostureModelLoader {

    const val MODEL_ASSET_NAME = "posture_lr.json"

    fun loadFromAssets(context: Context): LoadedLrModelState {
        val jsonText = try {
            context.assets.open(MODEL_ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: FileNotFoundException) {
            val decision = ModelPolicy.evaluate(null)
            return LoadedLrModelState(
                model = null,
                meta = null,
                decision = decision,
                warningMessage = decision.reason,
                defaultChoice = PostureModelChoice.RULES_V0
            )
        } catch (t: Throwable) {
            val meta = LrModelMeta(isValid = false)
            val decision = ModelPolicy.evaluate(meta)
            return LoadedLrModelState(
                model = null,
                meta = meta,
                decision = decision,
                warningMessage = "Could not read LR v1 model (${t.message ?: "I/O error"})",
                defaultChoice = PostureModelChoice.RULES_V0
            )
        }
        return parseProductionModelJson(jsonText)
    }

    /** Pure Kotlin parser/validator testable on JVM without Android Context. */
    fun parseProductionModelJson(jsonText: String?): LoadedLrModelState {
        if (jsonText.isNullOrBlank()) {
            val decision = ModelPolicy.evaluate(null)
            return LoadedLrModelState(
                model = null,
                meta = null,
                decision = decision,
                warningMessage = decision.reason,
                defaultChoice = PostureModelChoice.RULES_V0
            )
        }

        val meta = LrModel.parseMeta(jsonText)
        val decision = ModelPolicy.evaluate(meta)
        return try {
            val parsed = LrModel.fromJson(jsonText, allowSynthetic = false)
            val preferred = if (decision.allowLr && parsed.preferredModel == "lr_v1") {
                PostureModelChoice.LR_V1
            } else {
                PostureModelChoice.RULES_V0
            }
            LoadedLrModelState(
                model = parsed,
                meta = meta,
                decision = decision,
                warningMessage = if (decision.allowLr) null else decision.reason,
                defaultChoice = preferred
            )
        } catch (_: SyntheticModelException) {
            val synthMeta = meta?.copy(synthetic = true) ?: LrModelMeta(synthetic = true)
            val synthDecision = ModelPolicy.evaluate(synthMeta)
            LoadedLrModelState(
                model = null,
                meta = synthMeta,
                decision = synthDecision,
                warningMessage = synthDecision.reason,
                defaultChoice = PostureModelChoice.RULES_V0
            )
        } catch (_: Throwable) {
            val invalidMeta = LrModelMeta(isValid = false)
            val invalidDecision = ModelPolicy.evaluate(invalidMeta)
            LoadedLrModelState(
                model = null,
                meta = invalidMeta,
                decision = invalidDecision,
                warningMessage = invalidDecision.reason,
                defaultChoice = PostureModelChoice.RULES_V0
            )
        }
    }

    fun classifierFor(choice: PostureModelChoice, loaded: LoadedLrModelState): PostureClassifier {
        val model = loaded.model
        return if (choice == PostureModelChoice.LR_V1 && model != null && loaded.decision.allowLr) {
            LrClassifier(model)
        } else {
            RuleClassifier()
        }
    }
}
