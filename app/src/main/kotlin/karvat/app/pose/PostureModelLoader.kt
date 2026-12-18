package karvat.app.pose

import android.content.Context
import karvat.core.posture.LrClassifier
import karvat.core.posture.LrModel
import karvat.core.posture.PostureClassifier
import karvat.core.posture.RuleClassifier
import karvat.core.posture.SyntheticModelException
import java.io.FileNotFoundException

/** User-selectable posture classifier in Settings. */
enum class PostureModelChoice(val label: String) {
    RULES_V0("Rules v0"),
    LR_V1("LR v1")
}

/** Result of loading `assets/posture_lr.json` safely with fallback to Rules v0. */
data class LoadedLrModelState(
    val model: LrModel?,
    val warningMessage: String?,
    val defaultChoice: PostureModelChoice
)

/**
 * Loads `posture_lr.json` from Android assets and enforces production safety:
 * missing, malformed, or `"synthetic": true` models are refused and fall back to [RuleClassifier].
 */
object PostureModelLoader {

    const val MODEL_ASSET_NAME = "posture_lr.json"

    fun loadFromAssets(context: Context): LoadedLrModelState {
        val jsonText = try {
            context.assets.open(MODEL_ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: FileNotFoundException) {
            return LoadedLrModelState(
                model = null,
                warningMessage = "LR v1 model not installed yet — using Rules v0",
                defaultChoice = PostureModelChoice.RULES_V0
            )
        } catch (t: Throwable) {
            return LoadedLrModelState(
                model = null,
                warningMessage = "Could not read LR v1 model (${t.message ?: "I/O error"}) — using Rules v0",
                defaultChoice = PostureModelChoice.RULES_V0
            )
        }
        return parseProductionModelJson(jsonText)
    }

    /** Pure Kotlin parser/validator testable on JVM without Android Context. */
    fun parseProductionModelJson(jsonText: String?): LoadedLrModelState {
        if (jsonText.isNullOrBlank()) {
            return LoadedLrModelState(
                model = null,
                warningMessage = "LR v1 model not installed yet — using Rules v0",
                defaultChoice = PostureModelChoice.RULES_V0
            )
        }
        return try {
            val parsed = LrModel.fromJson(jsonText, allowSynthetic = false)
            val preferred = if (parsed.preferredModel == "lr_v1") {
                PostureModelChoice.LR_V1
            } else {
                PostureModelChoice.RULES_V0
            }
            LoadedLrModelState(
                model = parsed,
                warningMessage = null,
                defaultChoice = preferred
            )
        } catch (_: SyntheticModelException) {
            LoadedLrModelState(
                model = null,
                warningMessage = "Synthetic LR model refused — using Rules v0",
                defaultChoice = PostureModelChoice.RULES_V0
            )
        } catch (_: Throwable) {
            LoadedLrModelState(
                model = null,
                warningMessage = "Invalid LR model JSON — using Rules v0",
                defaultChoice = PostureModelChoice.RULES_V0
            )
        }
    }

    fun classifierFor(choice: PostureModelChoice, loaded: LoadedLrModelState): PostureClassifier {
        val model = loaded.model
        return if (choice == PostureModelChoice.LR_V1 && model != null) {
            LrClassifier(model)
        } else {
            RuleClassifier()
        }
    }
}
