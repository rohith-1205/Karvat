package karvat.core.posture

import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality

/** Bundled output from [PosturePipeline.evaluate] exposing intermediate features for UI tuning. */
data class PostureEvaluation(
    val observation: PostureObservation,
    val features: Features?,
    val pickedPose: List<Landmark>?
)

/**
 * Full single-frame posture pipeline:
 * pick person -> extract features -> pre-gate -> classify -> confidence gate.
 */
class PosturePipeline(
    private val classifier: PostureClassifier = RuleClassifier()
) {

    /** Produces a single deterministic [PostureObservation] from [frame] using [config]. */
    fun process(frame: PoseFrame, config: CameraConfig): PostureObservation =
        evaluate(frame, config).observation

    /** Runs the full pipeline and returns both the [PostureObservation] and extracted [Features]. */
    fun evaluate(frame: PoseFrame, config: CameraConfig): PostureEvaluation {
        val picked = PersonPicker.pick(frame.poses, config.bedRoi)
        if (picked == null) {
            return PostureEvaluation(
                observation = observation(frame, Posture.NO_PERSON, 0f, Quality.NO_PERSON),
                features = null,
                pickedPose = null
            )
        }

        val features = FeatureExtractor.extract(picked)
        if (features == null) {
            // Zero-length torso cannot produce normalized features; distinguish low visibility vs too small.
            val coreVis = PersonPicker.meanCoreVisibility(picked)
            val quality = if (coreVis < PostureConfig.MIN_CORE_VIS) {
                Quality.LOW_VISIBILITY
            } else {
                Quality.TOO_SMALL
            }
            return PostureEvaluation(
                observation = observation(frame, Posture.UNCLEAR, 0f, quality),
                features = null,
                pickedPose = picked
            )
        }

        val preQuality = QualityGate.checkPreClassification(features)
        if (preQuality != Quality.OK) {
            return PostureEvaluation(
                observation = observation(frame, Posture.UNCLEAR, 0f, preQuality),
                features = features,
                pickedPose = picked
            )
        }

        val classification = classifier.classifyWithSuggestion(features, config)
        val postQuality = QualityGate.checkPostClassification(
            confidence = classification.confidence,
            minConfidence = classifier.minConfidence
        )
        val finalPosture = if (postQuality == Quality.OK) classification.posture else Posture.UNCLEAR
        val suggestedSide = if (finalPosture.isValid) classification.suggestedSide else null

        return PostureEvaluation(
            observation = observation(frame, finalPosture, classification.confidence, postQuality, suggestedSide),
            features = features,
            pickedPose = picked
        )
    }

    private fun observation(
        frame: PoseFrame,
        posture: Posture,
        confidence: Float,
        quality: Quality,
        suggestedSide: Posture? = null
    ): PostureObservation = PostureObservation(
        timeMs = frame.timeMs,
        posture = posture,
        confidence = confidence,
        quality = quality,
        inferenceMs = frame.inferenceMs,
        backend = frame.backend,
        suggestedSide = suggestedSide
    )
}
