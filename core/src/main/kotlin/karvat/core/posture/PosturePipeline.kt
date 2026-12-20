package karvat.core.posture

import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import kotlin.math.hypot

/** Bundled output from [PosturePipeline.evaluate] exposing intermediate features and stabilizer diagnostics. */
data class PostureEvaluation(
    val observation: PostureObservation,
    val features: Features?,
    val pickedPose: List<Landmark>?,
    /** Index of [pickedPose] inside `PoseFrame.poses`, or null when no patient passed gating. */
    val pickedPoseIndex: Int? = null,
    val rawPosture: Posture? = null,
    val rawRollDeg: Float? = null,
    val smoothedPosture: Posture? = null,
    val medoidRollDeg: Float? = null,
    val circularStdDeg: Float? = null,
    val bufferSize: Int = 0,
    val consecutiveInvalid: Int = 0,
    val unclearReason: String? = null,
    val coreMinVisPres: Float? = null,
    val normalFlipped: Boolean = false,
    val headVisPres: Float = 0f,
    val nearestRefName: String? = null,
    val distSupineDeg: Float? = null,
    val distLeftDeg: Float? = null,
    val distRightDeg: Float? = null,
    val movementSuspected: Boolean = false,
    /** Normalized torso center of the picked patient pose, if a patient was found in the bed quad. */
    val torsoCenter: Point2D? = null,
    /** True when MediaPipe detected at least one person anywhere in the frame (even outside bed quad). */
    val anyPersonDetected: Boolean = false
)

/**
 * Full single-frame posture pipeline:
 * pick person -> extract features -> pre-gate -> classify -> optional 3D PostureStabilizer.
 */
class PosturePipeline(
    private val classifier: PostureClassifier = RuleClassifier(),
    private val useStabilizer: Boolean = true,
    val stabilizer: PostureStabilizer = PostureStabilizer()
) {
    @Volatile
    private var lastPatientHipMid: Point2D? = null

    /** Clears patient tracking continuity and stabilizer state (e.g. session reset). */
    fun resetTracking() {
        lastPatientHipMid = null
        stabilizer.onTrackingLost()
    }

    /** Clears stabilizer state because tracking was lost (camera lost, unbind, VIEW_LOST). */
    fun onTrackingLost() {
        stabilizer.onTrackingLost()
    }

    /** Clears stabilizer state directly after any calibration action (capture, check, swap, bed-box save). */
    fun onCalibrationChanged() {
        stabilizer.onCalibrationChanged()
    }

    /** Updates stabilizer stale timeout to match the active effective sample interval. */
    fun setSampleIntervalMs(sampleIntervalMs: Long) {
        stabilizer.setSampleIntervalMs(sampleIntervalMs)
    }

    /** Produces a single deterministic [PostureObservation] from [frame] using [config]. */
    fun process(frame: PoseFrame, config: CameraConfig): PostureObservation =
        evaluate(frame, config).observation

    /** Runs the full pipeline and returns both the [PostureObservation] and diagnostics. */
    fun evaluate(frame: PoseFrame, config: CameraConfig): PostureEvaluation {
        val pickedIndex = PersonPicker.pickIndex(
            poses = frame.poses,
            bedQuad = config.bedQuad,
            worldPoses = frame.worldPoses,
            lastPatientHipMid = lastPatientHipMid
        )
        if (pickedIndex == null) {
            // A single NO_PERSON frame behaves like any invalid frame: keep the buffer for 1–2
            // frames and clear only after 3 consecutive invalid/NO_PERSON frames or stale timeout.
            val stab = stabilizer.recordInvalidFrame(frame.timeMs, "No person in bed", Quality.NO_PERSON)
            return PostureEvaluation(
                observation = observation(frame, Posture.NO_PERSON, 0f, Quality.NO_PERSON),
                features = null,
                pickedPose = null,
                pickedPoseIndex = null,
                rawPosture = Posture.NO_PERSON,
                smoothedPosture = stab.posture,
                medoidRollDeg = stab.medoidRollDeg,
                circularStdDeg = stab.circularStdDeg,
                bufferSize = stab.bufferSize,
                consecutiveInvalid = stab.consecutiveInvalid,
                unclearReason = stab.reason,
                anyPersonDetected = frame.poses.isNotEmpty()
            )
        }
        val picked = frame.poses[pickedIndex]
        val hipMid = PersonPicker.hipMidpoint(picked)
        val torsoCenter = Point2D(
            x = (picked[PoseLandmarkIndex.LEFT_SHOULDER].x + picked[PoseLandmarkIndex.RIGHT_SHOULDER].x +
                picked[PoseLandmarkIndex.LEFT_HIP].x + picked[PoseLandmarkIndex.RIGHT_HIP].x) / 4f,
            y = (picked[PoseLandmarkIndex.LEFT_SHOULDER].y + picked[PoseLandmarkIndex.RIGHT_SHOULDER].y +
                picked[PoseLandmarkIndex.LEFT_HIP].y + picked[PoseLandmarkIndex.RIGHT_HIP].y) / 4f
        )
        val prevHipMid = lastPatientHipMid
        if (prevHipMid != null) {
            val jumpDist = hypot(hipMid.x - prevHipMid.x, hipMid.y - prevHipMid.y)
            if (jumpDist > PostureConfig.PATIENT_MATCH_MAX_DIST) {
                stabilizer.onPatientChanged()
            }
        }
        lastPatientHipMid = hipMid
        val worldPose = frame.worldPoses.getOrNull(pickedIndex)
        val coreMinVisPres = worldPose?.let(TorsoOrientation::meanCoreMinVisPresence)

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
            val reason = if (quality == Quality.LOW_VISIBILITY) {
                PostureStabilizer.REASON_COVERED_OR_UNSTEADY
            } else {
                "Too far from camera"
            }
            val stab = stabilizer.recordInvalidFrame(frame.timeMs, reason, quality)
            return PostureEvaluation(
                observation = observation(frame, Posture.UNCLEAR, 0f, quality),
                features = null,
                pickedPose = picked,
                pickedPoseIndex = pickedIndex,
                rawPosture = Posture.UNCLEAR,
                smoothedPosture = stab.posture,
                medoidRollDeg = stab.medoidRollDeg,
                circularStdDeg = stab.circularStdDeg,
                bufferSize = stab.bufferSize,
                consecutiveInvalid = stab.consecutiveInvalid,
                unclearReason = stab.reason,
                coreMinVisPres = coreMinVisPres,
                torsoCenter = torsoCenter,
                anyPersonDetected = frame.poses.isNotEmpty()
            )
        }

        val preQuality = QualityGate.checkPreClassification(features)
        if (preQuality != Quality.OK) {
            val reason = if (preQuality == Quality.LOW_VISIBILITY) {
                PostureStabilizer.REASON_COVERED_OR_UNSTEADY
            } else {
                "Too far from camera"
            }
            val stab = stabilizer.recordInvalidFrame(frame.timeMs, reason, preQuality)
            return PostureEvaluation(
                observation = observation(frame, Posture.UNCLEAR, 0f, preQuality),
                features = features,
                pickedPose = picked,
                pickedPoseIndex = pickedIndex,
                rawPosture = Posture.UNCLEAR,
                rawRollDeg = features.takeIf { it.hasRoll }?.rollDeg,
                smoothedPosture = stab.posture,
                medoidRollDeg = stab.medoidRollDeg,
                circularStdDeg = stab.circularStdDeg,
                bufferSize = stab.bufferSize,
                consecutiveInvalid = stab.consecutiveInvalid,
                unclearReason = stab.reason,
                coreMinVisPres = coreMinVisPres,
                torsoCenter = torsoCenter,
                anyPersonDetected = frame.poses.isNotEmpty()
            )
        }

        val rawClassification = classifier.classifyWithSuggestion(features, config)
        val rawPostQuality = QualityGate.checkPostClassification(
            confidence = rawClassification.confidence,
            minConfidence = classifier.minConfidence
        )
        val rawFinalPosture = if (rawPostQuality == Quality.OK) rawClassification.posture else Posture.UNCLEAR

        // Apply temporal roll stabilization for Rules v1 (3D) when a supine reference exists.
        if (useStabilizer && classifier is RuleClassifier && config.supineNormalRef != null) {
            val stabilized = stabilizer.update3d(
                rollDeg = features.takeIf { it.hasRoll }?.rollDeg,
                coreMinVisPres = coreMinVisPres ?: 0f,
                monotonicTimeMs = frame.timeMs,
                sideSign = config.sideSign,
                reportLeftRight = config.reportLeftRight,
                hasSupineRef = true,
                leftRollRefDeg = config.leftRollRefDeg,
                rightRollRefDeg = config.rightRollRefDeg
            )
            val suggestedSide = if (stabilized.posture.isValid) stabilized.suggestedSide else null
            val rawRoll = features.takeIf { it.hasRoll }?.rollDeg
            val medoid = stabilized.medoidRollDeg
            val rollDiff = if (rawRoll != null && medoid != null) {
                RollReferenceClassifier.circularDistanceDeg(rawRoll, medoid)
            } else {
                0f
            }
            val std = stabilized.circularStdDeg ?: 0f
            val classDiffers = rawFinalPosture.isValid &&
                stabilized.posture.isValid &&
                rawFinalPosture != stabilized.posture
            val movementSuspected = rollDiff >= PostureConfig.MOVEMENT_ROLL_DIFF_DEG ||
                std > PostureConfig.MOVEMENT_STD_DEG ||
                classDiffers
            return PostureEvaluation(
                observation = observation(
                    frame = frame,
                    posture = stabilized.posture,
                    confidence = stabilized.confidence,
                    quality = stabilized.quality,
                    suggestedSide = suggestedSide
                ),
                features = features,
                pickedPose = picked,
                pickedPoseIndex = pickedIndex,
                rawPosture = rawFinalPosture,
                rawRollDeg = rawRoll,
                smoothedPosture = stabilized.posture,
                medoidRollDeg = medoid,
                circularStdDeg = stabilized.circularStdDeg,
                bufferSize = stabilized.bufferSize,
                consecutiveInvalid = stabilized.consecutiveInvalid,
                unclearReason = stabilized.reason,
                coreMinVisPres = coreMinVisPres,
                normalFlipped = features.normalFlipped,
                headVisPres = features.headVisPres,
                nearestRefName = stabilized.nearestRefName,
                distSupineDeg = stabilized.distSupineDeg,
                distLeftDeg = stabilized.distLeftDeg,
                distRightDeg = stabilized.distRightDeg,
                movementSuspected = movementSuspected,
                torsoCenter = torsoCenter,
                anyPersonDetected = frame.poses.isNotEmpty()
            )
        }

        val suggestedSide = if (rawFinalPosture.isValid) rawClassification.suggestedSide else null
        return PostureEvaluation(
            observation = observation(frame, rawFinalPosture, rawClassification.confidence, rawPostQuality, suggestedSide),
            features = features,
            pickedPose = picked,
            pickedPoseIndex = pickedIndex,
            rawPosture = rawFinalPosture,
            rawRollDeg = features.takeIf { it.hasRoll }?.rollDeg,
            smoothedPosture = rawFinalPosture,
            medoidRollDeg = features.takeIf { it.hasRoll }?.rollDeg,
            circularStdDeg = 0f,
            bufferSize = if (features.hasRoll) 1 else 0,
            consecutiveInvalid = 0,
            unclearReason = if (rawFinalPosture.isValid) null else PostureStabilizer.REASON_COVERED_OR_UNSTEADY,
            coreMinVisPres = coreMinVisPres,
            torsoCenter = torsoCenter,
            anyPersonDetected = frame.poses.isNotEmpty()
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
