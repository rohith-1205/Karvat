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
    val pickedPose: List<Landmark>?,
    /** Index of [pickedPose] inside `PoseFrame.poses`, or null when no patient passed gating. */
    val pickedPoseIndex: Int? = null
)

/**
 * Full single-frame posture pipeline:
 * pick person -> extract features -> pre-gate -> classify -> confidence gate.
 */
class PosturePipeline(
    private val classifier: PostureClassifier = RuleClassifier()
) {
    @Volatile
    private var lastPatientHipMid: Point2D? = null

    /** Clears patient tracking continuity (e.g. when recalibrating or switching sessions). */
    fun resetTracking() {
        lastPatientHipMid = null
    }

    /** Produces a single deterministic [PostureObservation] from [frame] using [config]. */
    fun process(frame: PoseFrame, config: CameraConfig): PostureObservation =
        evaluate(frame, config).observation

    /** Runs the full pipeline and returns both the [PostureObservation] and extracted [Features]. */
    fun evaluate(frame: PoseFrame, config: CameraConfig): PostureEvaluation {
        val pickedIndex = PersonPicker.pickIndex(
            poses = frame.poses,
            bedRoi = config.bedRoi,
            worldPoses = frame.worldPoses,
            lastPatientHipMid = lastPatientHipMid
        )
        if (pickedIndex == null) {
            return PostureEvaluation(
                observation = observation(frame, Posture.NO_PERSON, 0f, Quality.NO_PERSON),
                features = null,
                pickedPose = null,
                pickedPoseIndex = null
            )
        }
        val picked = frame.poses[pickedIndex]
        lastPatientHipMid = PersonPicker.hipMidpoint(picked)
        val worldPose = frame.worldPoses.getOrNull(pickedIndex)

        val features = FeatureExtractor.extract(
            pose = picked,
            worldPose = worldPose,
            supineNormalRef = config.supineNormalRef
        )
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
                pickedPose = picked,
                pickedPoseIndex = pickedIndex
            )
        }

        val preQuality = QualityGate.checkPreClassification(features)
        if (preQuality != Quality.OK) {
            return PostureEvaluation(
                observation = observation(frame, Posture.UNCLEAR, 0f, preQuality),
                features = features,
                pickedPose = picked,
                pickedPoseIndex = pickedIndex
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
            pickedPose = picked,
            pickedPoseIndex = pickedIndex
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
