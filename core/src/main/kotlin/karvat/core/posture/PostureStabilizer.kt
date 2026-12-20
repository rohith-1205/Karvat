package karvat.core.posture

import karvat.core.model.Posture
import karvat.core.model.Quality
import kotlin.math.abs

/** Timestamped valid roll angle stored in [PostureStabilizer]'s sliding buffer. */
data class RollSample(
    val rollDeg: Float,
    /** Monotonic timestamp from SystemClock.elapsedRealtime (never wall-clock time). */
    val monotonicTimeMs: Long
)

/** Diagnostic and classification output produced by [PostureStabilizer]. */
data class StabilizedResult(
    val posture: Posture,
    val confidence: Float,
    val quality: Quality,
    val suggestedSide: Posture?,
    /** Plain-English reason when [posture] is UNCLEAR ("Settling", "Covered or unsteady view", etc.). */
    val reason: String?,
    val medoidRollDeg: Float?,
    val circularStdDeg: Float?,
    val bufferSize: Int,
    val consecutiveInvalid: Int,
    val isStale: Boolean,
    val nearestRefName: String? = null,
    val distSupineDeg: Float? = null,
    val distLeftDeg: Float? = null,
    val distRightDeg: Float? = null
)

/**
 * Temporal roll stabilizer (circular medoid + circular std-dev blanket guard + hysteresis)
 * running in `:core/posture` independently of `CareEngine`'s debouncer.
 *
 * Why this exists:
 * - Single-frame 3D roll angles jitter under blankets and near 35°–55°, causing UI flicker.
 * - MediaPipe can still report high visibility for guessed landmarks under a blanket, so
 *   circular std-dev of recent roll angles is the primary blanket/occlusion signal.
 * - A single invalid frame does NOT wipe the buffer; only 3 consecutive invalid frames,
 *   > 5 s monotonic without a valid frame, patient change, tracking loss, or calibration change clears it.
 */
class PostureStabilizer(
    private val maxBufferSize: Int = PostureConfig.STABILIZER_BUFFER_SIZE,
    private val minSamples: Int = PostureConfig.STABILIZER_MIN_SAMPLES,
    private val maxConsecutiveInvalid: Int = PostureConfig.STABILIZER_MAX_CONSECUTIVE_INVALID,
    private var maxStaleMs: Long = PostureConfig.STABILIZER_MAX_STALE_MS,
    private val maxCircularStdDeg: Float = PostureConfig.STABILIZER_MAX_CIRCULAR_STD_DEG,
    private val minCoreVis3d: Float = PostureConfig.MIN_CORE_VIS_3D
) {
    /**
     * Scales the stale timeout with the active effective sample interval (including thermal
     * throttling). Care mode samples every 5 s (and warm devices every 10 s), so a fixed 5 s
     * timeout would wipe the buffer on every frame under normal scheduling jitter.
     */
    fun setSampleIntervalMs(sampleIntervalMs: Long) {
        synchronized(lock) {
            maxStaleMs = PostureConfig.staleTimeoutMsFor(sampleIntervalMs)
        }
    }
    private enum class StableClass {
        SUPINE,
        LEFT_SIDE,
        RIGHT_SIDE
    }

    private val lock = Any()
    private val buffer = ArrayDeque<RollSample>(maxBufferSize)
    private var lastValidTimeMs: Long? = null
    private var consecutiveInvalid = 0
    private var previousStableClass: StableClass? = null

    /** Clears buffer and hysteresis because PersonPicker switched to a different patient. */
    fun onPatientChanged() {
        synchronized(lock) {
            clearEverythingLocked()
        }
    }

    /** Clears buffer and hysteresis because tracking was lost (NO_PERSON / camera lost / VIEW_LOST). */
    fun onTrackingLost() {
        synchronized(lock) {
            clearEverythingLocked()
        }
    }

    /** Clears buffer and hysteresis because calibration changed (capture/check/swap/bed-box save). */
    fun onCalibrationChanged() {
        synchronized(lock) {
            clearEverythingLocked()
        }
    }

    /** Records an external invalid frame (e.g. LOW_VISIBILITY / TOO_SMALL) without clearing on frame 1–2. */
    fun recordInvalidFrame(monotonicTimeMs: Long, reason: String, quality: Quality): StabilizedResult {
        synchronized(lock) {
            return handleInvalidFrameLocked(monotonicTimeMs, reason, quality)
        }
    }

    /**
     * Updates the stabilizer with one fresh 3D roll frame using a monotonic timestamp.
     * Returns the observation to pass to CareEngine (never replays a held display label).
     */
    fun update3d(
        rollDeg: Float?,
        coreMinVisPres: Float,
        monotonicTimeMs: Long,
        sideSign: Int,
        reportLeftRight: Boolean,
        hasSupineRef: Boolean,
        leftRollRefDeg: Float? = null,
        rightRollRefDeg: Float? = null
    ): StabilizedResult {
        synchronized(lock) {
            if (isMonotonicGapStaleLocked(monotonicTimeMs)) {
                clearBufferAndStableClassLocked()
            }

            if (!hasSupineRef || rollDeg == null) {
                return handleInvalidFrameLocked(
                    monotonicTimeMs = monotonicTimeMs,
                    reason = REASON_COVERED_OR_UNSTEADY,
                    quality = Quality.LOW_CONFIDENCE
                )
            }

            if (coreMinVisPres < minCoreVis3d) {
                return handleInvalidFrameLocked(
                    monotonicTimeMs = monotonicTimeMs,
                    reason = REASON_COVERED_OR_UNSTEADY,
                    quality = Quality.LOW_VISIBILITY
                )
            }

            consecutiveInvalid = 0
            lastValidTimeMs = monotonicTimeMs

            if (buffer.size >= maxBufferSize) {
                buffer.removeFirst()
            }
            buffer.addLast(RollSample(CircularStats.normalizeAngleDeg(rollDeg), monotonicTimeMs))

            // Fast re-anchor: if the last 3 valid rolls agree tightly (std <= 12°) and jumped
            // >= 40° from the older buffer samples, drop the old samples so a real turn registers
            // in 3 frames instead of waiting for the full buffer to turn over.
            if (buffer.size > PostureConfig.REANCHOR_MIN_SAMPLES) {
                val allSamples = buffer.toList()
                val olderAngles = allSamples.dropLast(PostureConfig.REANCHOR_MIN_SAMPLES).map { it.rollDeg }
                val olderMedoid = CircularStats.circularMedoidDeg(olderAngles)
                val tailSamples = allSamples.takeLast(PostureConfig.REANCHOR_MIN_SAMPLES)
                val tailAngles = tailSamples.map { it.rollDeg }
                val tailMedoid = CircularStats.circularMedoidDeg(tailAngles)
                val tailStd = CircularStats.circularStdDevDeg(tailAngles)
                if (olderMedoid != null &&
                    tailMedoid != null &&
                    tailStd != null &&
                    tailStd <= PostureConfig.REANCHOR_MAX_STD_DEG &&
                    RollReferenceClassifier.circularDistanceDeg(tailMedoid, olderMedoid) >=
                    PostureConfig.REANCHOR_MIN_JUMP_DEG
                ) {
                    buffer.clear()
                    buffer.addAll(tailSamples)
                }
            }

            val angles = buffer.map { it.rollDeg }
            val medoid = CircularStats.circularMedoidDeg(angles)
            val stdDeg = CircularStats.circularStdDevDeg(angles)

            if (buffer.size < minSamples || medoid == null || stdDeg == null) {
                return StabilizedResult(
                    posture = Posture.UNCLEAR,
                    confidence = 0f,
                    quality = Quality.LOW_CONFIDENCE,
                    suggestedSide = null,
                    reason = REASON_SETTLING,
                    medoidRollDeg = medoid,
                    circularStdDeg = stdDeg,
                    bufferSize = buffer.size,
                    consecutiveInvalid = consecutiveInvalid,
                    isStale = false
                )
            }

            // Primary blanket signal: MediaPipe can report fairly high visibility for guessed
            // points under a blanket, so high roll jitter is caught by circular std-dev first.
            if (stdDeg > maxCircularStdDeg) {
                return StabilizedResult(
                    posture = Posture.UNCLEAR,
                    confidence = 0f,
                    quality = Quality.LOW_CONFIDENCE,
                    suggestedSide = null,
                    reason = REASON_COVERED_OR_UNSTEADY,
                    medoidRollDeg = medoid,
                    circularStdDeg = stdDeg,
                    bufferSize = buffer.size,
                    consecutiveInvalid = consecutiveInvalid,
                    isStale = false
                )
            }

            return applyHysteresisLocked(
                medoid = medoid,
                stdDeg = stdDeg,
                sideSign = sideSign,
                reportLeftRight = reportLeftRight,
                leftRollRefDeg = leftRollRefDeg,
                rightRollRefDeg = rightRollRefDeg
            )
        }
    }

    private fun applyHysteresisLocked(
        medoid: Float,
        stdDeg: Float,
        sideSign: Int,
        reportLeftRight: Boolean,
        leftRollRefDeg: Float? = null,
        rightRollRefDeg: Float? = null
    ): StabilizedResult {
        if (leftRollRefDeg != null || rightRollRefDeg != null) {
            val prevPosture = when (previousStableClass) {
                StableClass.SUPINE -> Posture.SUPINE
                StableClass.LEFT_SIDE -> Posture.LEFT_SIDE
                StableClass.RIGHT_SIDE -> Posture.RIGHT_SIDE
                null -> null
            }
            val decision = RollReferenceClassifier.classify(
                rollDeg = medoid,
                leftRefDeg = leftRollRefDeg,
                rightRefDeg = rightRollRefDeg,
                reportLeftRight = reportLeftRight,
                previousStableClass = prevPosture
            )
            if (decision.posture.isValid) {
                previousStableClass = when (decision.suggestedSide ?: decision.posture) {
                    Posture.SUPINE -> StableClass.SUPINE
                    Posture.LEFT_SIDE -> StableClass.LEFT_SIDE
                    Posture.RIGHT_SIDE -> StableClass.RIGHT_SIDE
                    else -> previousStableClass
                }
            }
            return StabilizedResult(
                posture = decision.posture,
                confidence = decision.confidence,
                quality = decision.quality,
                suggestedSide = decision.suggestedSide,
                reason = decision.reason,
                medoidRollDeg = medoid,
                circularStdDeg = stdDeg,
                bufferSize = buffer.size,
                consecutiveInvalid = consecutiveInvalid,
                isStale = false,
                nearestRefName = decision.nearestRefName,
                distSupineDeg = decision.distSupineDeg,
                distLeftDeg = decision.distLeftDeg,
                distRightDeg = decision.distRightDeg
            )
        }

        val absMedoid = abs(medoid)

        if (absMedoid <= PostureConfig.ROLL_SUPINE_MAX_DEG) {
            previousStableClass = StableClass.SUPINE
            val ratio = (absMedoid / PostureConfig.ROLL_SUPINE_MAX_DEG).coerceIn(0f, 1f)
            val confidence = MAX_CONF - ratio * ROLL_CONF_DROP
            return StabilizedResult(
                posture = Posture.SUPINE,
                confidence = confidence,
                quality = Quality.OK,
                suggestedSide = null,
                reason = null,
                medoidRollDeg = medoid,
                circularStdDeg = stdDeg,
                bufferSize = buffer.size,
                consecutiveInvalid = consecutiveInvalid,
                isStale = false
            )
        }

        if (absMedoid >= PostureConfig.ROLL_SIDE_MIN_DEG && absMedoid <= PostureConfig.ROLL_SIDE_MAX_DEG) {
            val guessedSide = if (medoid * sideSign >= 0f) Posture.LEFT_SIDE else Posture.RIGHT_SIDE
            previousStableClass = if (guessedSide == Posture.LEFT_SIDE) {
                StableClass.LEFT_SIDE
            } else {
                StableClass.RIGHT_SIDE
            }
            val halfBand = PostureConfig.ROLL_SIDE_NOMINAL_DEG - PostureConfig.ROLL_SIDE_MIN_DEG
            val distFromNominal = abs(absMedoid - PostureConfig.ROLL_SIDE_NOMINAL_DEG)
            val ratio = (distFromNominal / halfBand).coerceIn(0f, 1f)
            val confidence = MAX_CONF - ratio * ROLL_CONF_DROP
            val posture = if (reportLeftRight) guessedSide else Posture.SIDE
            return StabilizedResult(
                posture = posture,
                confidence = confidence,
                quality = Quality.OK,
                suggestedSide = guessedSide,
                reason = null,
                medoidRollDeg = medoid,
                circularStdDeg = stdDeg,
                bufferSize = buffer.size,
                consecutiveInvalid = consecutiveInvalid,
                isStale = false
            )
        }

        // Hysteresis gap (35°..55°): keep previous stable class only when backed by fresh steady frames.
        if (absMedoid > PostureConfig.ROLL_SUPINE_MAX_DEG && absMedoid < PostureConfig.ROLL_SIDE_MIN_DEG) {
            val held = previousStableClass
            if (held != null) {
                return when (held) {
                    StableClass.SUPINE -> StabilizedResult(
                        posture = Posture.SUPINE,
                        confidence = HYSTERESIS_CONF,
                        quality = Quality.OK,
                        suggestedSide = null,
                        reason = null,
                        medoidRollDeg = medoid,
                        circularStdDeg = stdDeg,
                        bufferSize = buffer.size,
                        consecutiveInvalid = consecutiveInvalid,
                        isStale = false
                    )
                    StableClass.LEFT_SIDE, StableClass.RIGHT_SIDE -> {
                        val side = if (held == StableClass.LEFT_SIDE) Posture.LEFT_SIDE else Posture.RIGHT_SIDE
                        val posture = if (reportLeftRight) side else Posture.SIDE
                        StabilizedResult(
                            posture = posture,
                            confidence = HYSTERESIS_CONF,
                            quality = Quality.OK,
                            suggestedSide = side,
                            reason = null,
                            medoidRollDeg = medoid,
                            circularStdDeg = stdDeg,
                            bufferSize = buffer.size,
                            consecutiveInvalid = consecutiveInvalid,
                            isStale = false
                        )
                    }
                }
            }
            return StabilizedResult(
                posture = Posture.UNCLEAR,
                confidence = 0f,
                quality = Quality.LOW_CONFIDENCE,
                suggestedSide = null,
                reason = REASON_BETWEEN_POSITIONS,
                medoidRollDeg = medoid,
                circularStdDeg = stdDeg,
                bufferSize = buffer.size,
                consecutiveInvalid = consecutiveInvalid,
                isStale = false
            )
        }

        // Prone or inverted (> 125°) stays UNCLEAR.
        return StabilizedResult(
            posture = Posture.UNCLEAR,
            confidence = 0f,
            quality = Quality.LOW_CONFIDENCE,
            suggestedSide = null,
            reason = REASON_COVERED_OR_UNSTEADY,
            medoidRollDeg = medoid,
            circularStdDeg = stdDeg,
            bufferSize = buffer.size,
            consecutiveInvalid = consecutiveInvalid,
            isStale = false
        )
    }

    private fun handleInvalidFrameLocked(
        monotonicTimeMs: Long,
        reason: String,
        quality: Quality
    ): StabilizedResult {
        consecutiveInvalid++
        val staleByTime = isMonotonicGapStaleLocked(monotonicTimeMs)
        val staleByCount = consecutiveInvalid >= maxConsecutiveInvalid
        val isStale = staleByCount || staleByTime
        if (isStale) {
            clearBufferAndStableClassLocked()
        }
        val angles = buffer.map { it.rollDeg }
        return StabilizedResult(
            posture = Posture.UNCLEAR,
            confidence = 0f,
            quality = quality,
            suggestedSide = null,
            reason = reason,
            medoidRollDeg = CircularStats.circularMedoidDeg(angles),
            circularStdDeg = CircularStats.circularStdDevDeg(angles),
            bufferSize = buffer.size,
            consecutiveInvalid = consecutiveInvalid,
            isStale = isStale
        )
    }

    private fun isMonotonicGapStaleLocked(monotonicTimeMs: Long): Boolean {
        val lastValid = lastValidTimeMs ?: return false
        return (monotonicTimeMs - lastValid) > maxStaleMs
    }

    private fun clearBufferAndStableClassLocked() {
        buffer.clear()
        previousStableClass = null
    }

    private fun clearEverythingLocked() {
        buffer.clear()
        lastValidTimeMs = null
        consecutiveInvalid = 0
        previousStableClass = null
    }

    companion object {
        const val REASON_SETTLING = "Settling"
        const val REASON_COVERED_OR_UNSTEADY = "Covered or unsteady view"
        const val REASON_BETWEEN_POSITIONS = "Between back and side"
        private const val MAX_CONF = 1.0f
        private const val ROLL_CONF_DROP = 0.25f
        private const val HYSTERESIS_CONF = 0.75f
    }
}
