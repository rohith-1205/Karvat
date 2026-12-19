package karvat.core.posture

import karvat.core.model.Posture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Thrown when attempting to load a model JSON marked `"synthetic": true` into the live app. */
class SyntheticModelException(message: String) : IllegalArgumentException(message)

/**
 * Validated parameters for a multinomial logistic-regression posture classifier exported by
 * `ml/train_eval.py`. Kept pure Kotlin so `:core` has zero Android dependencies.
 */
data class LrModel(
    val version: String,
    val synthetic: Boolean,
    val classes: List<Posture>,
    val featureNames: List<String>,
    val mean: FloatArray,
    val scale: FloatArray,
    val weights: Array<FloatArray>,
    val bias: FloatArray,
    val trainedSideSign: Int,
    val reportLeftRight: Boolean,
    val minConfidence: Float,
    val preferredModel: String,
    val trainedOnSubjects: Int,
    val trainedOnRows: Int,
    val trainedDate: String,
    val evaluation: LrModelMeta? = null
) {
    companion object {
        val LEGACY_FEATURE_NAMES = (1..12).map { "f$it" }
        val EXPECTED_FEATURE_NAMES = (1..15).map { "f$it" }
        val SUPPORTED_FEATURE_SETS = setOf(LEGACY_FEATURE_NAMES, EXPECTED_FEATURE_NAMES)
        val EXPECTED_CLASS_SET = setOf(Posture.SUPINE, Posture.LEFT_SIDE, Posture.RIGHT_SIDE)

        /**
         * Parses and validates a posture LR model JSON string.
         * By default ([allowSynthetic] = false), models marked `"synthetic": true` are refused.
         */
        fun fromJson(jsonString: String, allowSynthetic: Boolean = false): LrModel {
            val root = try {
                Json.parseToJsonElement(jsonString).jsonObject
            } catch (e: Exception) {
                throw IllegalArgumentException("Invalid posture LR model JSON: ${e.message}", e)
            }

            val isSynthetic = root.optionalBoolean("synthetic") ?: false
            if (isSynthetic && !allowSynthetic) {
                throw SyntheticModelException(
                    "Refusing to load posture model marked synthetic=true outside tests."
                )
            }

            val version = root.requiredString("version")
            val featureNames = root.requiredStringList("feature_names")
            require(featureNames in SUPPORTED_FEATURE_SETS) {
                "Expected feature_names $EXPECTED_FEATURE_NAMES (or legacy $LEGACY_FEATURE_NAMES), got $featureNames"
            }

            val rawClasses = root.requiredStringList("classes")
            val parsedClasses = rawClasses.map { name ->
                Posture.entries.firstOrNull { it.name == name }
                    ?: throw IllegalArgumentException("Unknown posture class in model JSON: $name")
            }
            require(parsedClasses.size == EXPECTED_CLASS_SET.size && parsedClasses.toSet() == EXPECTED_CLASS_SET) {
                "Expected classes $EXPECTED_CLASS_SET, got $rawClasses"
            }

            val featureCount = featureNames.size
            val classCount = parsedClasses.size

            val mean = root.requiredFloatArray("mean", featureCount)
            val scale = root.requiredFloatArray("scale", featureCount)
            scale.forEachIndexed { idx, value ->
                require(value > 0f) { "scale[$idx] must be > 0, got $value" }
            }

            val weightsArr = root["weights"]?.jsonArray
                ?: throw IllegalArgumentException("Missing 'weights' matrix in model JSON")
            require(weightsArr.size == classCount) {
                "Expected weights row count $classCount, got ${weightsArr.size}"
            }
            val weights = Array(classCount) { rowIdx ->
                val row = weightsArr[rowIdx].jsonArray
                require(row.size == featureCount) {
                    "Expected weights[$rowIdx] length $featureCount, got ${row.size}"
                }
                FloatArray(featureCount) { colIdx ->
                    row[colIdx].jsonPrimitive.floatOrNull
                        ?: throw IllegalArgumentException("Non-numeric weights[$rowIdx][$colIdx]")
                }
            }

            val bias = root.requiredFloatArray("bias", classCount)
            val trainedSideSign = root.optionalInt("trained_side_sign") ?: 1
            require(trainedSideSign == 1 || trainedSideSign == -1) {
                "trained_side_sign must be +1 or -1, got $trainedSideSign"
            }

            val reportLeftRight = root.optionalBoolean("report_left_right") ?: false
            val minConfidence = root.optionalFloat("min_confidence") ?: PostureConfig.MIN_CONFIDENCE
            val preferredModel = root.optionalString("preferred_model") ?: "lr_v1"

            val trainedOn = root["trained_on"]?.jsonObject
            val nSubjects = trainedOn?.optionalInt("n_subjects") ?: 0
            val nRows = trainedOn?.optionalInt("n_rows") ?: 0
            val trainedDate = trainedOn?.optionalString("date") ?: ""

            val evaluation = parseMetaObject(root)

            return LrModel(
                version = version,
                synthetic = isSynthetic,
                classes = parsedClasses,
                featureNames = featureNames,
                mean = mean,
                scale = scale,
                weights = weights,
                bias = bias,
                trainedSideSign = trainedSideSign,
                reportLeftRight = reportLeftRight,
                minConfidence = minConfidence,
                preferredModel = preferredModel,
                trainedOnSubjects = nSubjects,
                trainedOnRows = nRows,
                trainedDate = trainedDate,
                evaluation = evaluation
            )
        }

        /**
         * Extracts [LrModelMeta] from [jsonString] without throwing, so [ModelPolicy] can
         * produce a clear refusal reason even when the model is synthetic or malformed.
         * Returns `null` if [jsonString] is null/blank.
         */
        fun parseMeta(jsonString: String?): LrModelMeta? {
            if (jsonString.isNullOrBlank()) return null
            return try {
                val root = Json.parseToJsonElement(jsonString).jsonObject
                // Validate core model arrays/fields before reporting metadata as valid.
                fromJson(jsonString, allowSynthetic = true)
                parseMetaObject(root) ?: LrModelMeta(isValid = false)
            } catch (_: Throwable) {
                LrModelMeta(isValid = false)
            }
        }

        private fun parseMetaObject(root: JsonObject): LrModelMeta? {
            val evalObj = root["evaluation"]?.jsonObject ?: return null
            val topSynthetic = root.optionalBoolean("synthetic") ?: false
            val evalSynthetic = evalObj.optionalBoolean("synthetic") ?: false
            val parsedFeatures = root["feature_names"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
                ?: emptyList()
            return LrModelMeta(
                method = evalObj.optionalString("method") ?: "",
                nSubjects = evalObj.optionalInt("n_subjects") ?: 0,
                nRows = evalObj.optionalInt("n_rows") ?: 0,
                lrMacroF1 = evalObj.optionalFloat("lr_macro_f1") ?: 0f,
                rulesMacroF1 = evalObj.optionalFloat("rules_macro_f1") ?: 0f,
                lrBalancedAccLr = evalObj.optionalFloat("lr_balanced_acc_lr") ?: 0f,
                reportLeftRight = evalObj.optionalBoolean("report_left_right") ?: false,
                comparison = evalObj.optionalString("comparison") ?: "",
                synthetic = topSynthetic || evalSynthetic,
                modelVersion = evalObj.optionalString("model_version")
                    ?: root.optionalString("version")
                    ?: "",
                isValid = true,
                featureNames = parsedFeatures
            )
        }

        private fun JsonObject.requiredString(key: String): String =
            this[key]?.jsonPrimitive?.contentOrNull
                ?: throw IllegalArgumentException("Missing string field '$key' in model JSON")

        private fun JsonObject.optionalString(key: String): String? =
            this[key]?.jsonPrimitive?.contentOrNull

        private fun JsonObject.optionalBoolean(key: String): Boolean? =
            this[key]?.jsonPrimitive?.booleanOrNull

        private fun JsonObject.optionalInt(key: String): Int? =
            this[key]?.jsonPrimitive?.intOrNull

        private fun JsonObject.optionalFloat(key: String): Float? =
            this[key]?.jsonPrimitive?.floatOrNull

        private fun JsonObject.requiredStringList(key: String): List<String> {
            val arr: JsonArray = this[key]?.jsonArray
                ?: throw IllegalArgumentException("Missing array field '$key' in model JSON")
            return arr.map { elem ->
                elem.jsonPrimitive.contentOrNull
                    ?: throw IllegalArgumentException("Non-string entry in '$key'")
            }
        }

        private fun JsonObject.requiredFloatArray(key: String, expectedSize: Int): FloatArray {
            val arr = this[key]?.jsonArray
                ?: throw IllegalArgumentException("Missing array field '$key' in model JSON")
            require(arr.size == expectedSize) {
                "Expected '$key' length $expectedSize, got ${arr.size}"
            }
            return FloatArray(expectedSize) { idx ->
                arr[idx].jsonPrimitive.floatOrNull
                    ?: throw IllegalArgumentException("Non-numeric entry in '$key[$idx]'")
            }
        }
    }
}
