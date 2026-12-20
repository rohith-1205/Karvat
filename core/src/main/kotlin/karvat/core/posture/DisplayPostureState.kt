package karvat.core.posture

import karvat.core.care.CareStateType
import karvat.core.model.Posture
import karvat.core.model.PostureObservation

/**
 * Pure UI display state for Home's "Now seeing" row.
 *
 * CRITICAL SAFETY BOUNDARY:
 * This state is strictly for display smoothing on the Home screen. A held/dimmed display
 * label is NEVER fed back to CareEngine as an observation.
 */
data class DisplayPostureSnapshot(
    val mainPosture: Posture,
    val nowSeeingPosture: Posture,
    val nowSeeingLabel: String,
    /** True during 1–2 brief invalid frames while keeping the previous display label dimmed. */
    val isDimmedLowConfidence: Boolean,
    val showLowConfidenceDot: Boolean,
    /** Shown as "Last stable: <posture>" after >= 3 invalid frames or > 5 s monotonic stale. */
    val lastStablePosture: Posture?,
    val unclearReason: String?,
    val isViewLost: Boolean,
    val consecutiveInvalid: Int
)

/**
 * Tracks Home's "Now seeing" display state independently of CareEngine.
 *
 * Display rules:
 * - CareEngine VIEW_LOST -> unchanged VIEW_LOST presentation.
 * - Valid observation -> "Now seeing: <smoothed label>".
 * - 1–2 consecutive invalid frames (within 5 s monotonic) -> keep previous label, dimmed + dot.
 * - >= 3 consecutive invalid frames or > 5 s monotonic -> "Now seeing: Unclear — <reason>" + "Last stable: <posture>".
 */
class DisplayPostureTracker(
    private val maxHoldInvalidFrames: Int = PostureConfig.STABILIZER_MAX_CONSECUTIVE_INVALID - 1,
    @Volatile private var maxStaleMs: Long = PostureConfig.STABILIZER_MAX_STALE_MS
) {
    /**
     * Scales the display-hold stale timeout with the active effective sample interval (including
     * thermal throttling). Care mode samples every 5 s, so a fixed 5 s window drops held labels
     * on the very first brief invalid frame.
     */
    fun setSampleIntervalMs(sampleIntervalMs: Long) {
        maxStaleMs = PostureConfig.staleTimeoutMsFor(sampleIntervalMs)
    }

    private var lastValidPosture: Posture? = null
    private var lastValidMonotonicMs: Long? = null
    private var consecutiveInvalid = 0

    fun reset() {
        lastValidPosture = null
        lastValidMonotonicMs = null
        consecutiveInvalid = 0
    }

    fun update(
        observation: PostureObservation,
        careStateType: CareStateType,
        careStablePosture: Posture,
        unclearReason: String?,
        monotonicTimeMs: Long
    ): DisplayPostureSnapshot {
        if (careStateType == CareStateType.VIEW_LOST) {
            return DisplayPostureSnapshot(
                mainPosture = careStablePosture,
                nowSeeingPosture = Posture.UNCLEAR,
                nowSeeingLabel = "Unclear — view lost",
                isDimmedLowConfidence = false,
                showLowConfidenceDot = false,
                lastStablePosture = careStablePosture.takeIf { it.isValid },
                unclearReason = "View lost",
                isViewLost = true,
                consecutiveInvalid = consecutiveInvalid
            )
        }

        if (observation.posture.isValid) {
            lastValidPosture = observation.posture
            lastValidMonotonicMs = monotonicTimeMs
            consecutiveInvalid = 0
            return DisplayPostureSnapshot(
                mainPosture = careStablePosture,
                nowSeeingPosture = observation.posture,
                nowSeeingLabel = labelFor(observation.posture),
                isDimmedLowConfidence = false,
                showLowConfidenceDot = false,
                lastStablePosture = null,
                unclearReason = null,
                isViewLost = false,
                consecutiveInvalid = 0
            )
        }

        consecutiveInvalid++
        val heldPosture = lastValidPosture
        val lastMs = lastValidMonotonicMs
        val isWithinStaleWindow = lastMs != null && (monotonicTimeMs - lastMs) <= maxStaleMs

        // Keep showing the previous valid label (dimmed, with dot) only for 1–2 brief invalid frames.
        if (heldPosture != null && consecutiveInvalid <= maxHoldInvalidFrames && isWithinStaleWindow) {
            return DisplayPostureSnapshot(
                mainPosture = careStablePosture,
                nowSeeingPosture = heldPosture,
                nowSeeingLabel = labelFor(heldPosture),
                isDimmedLowConfidence = true,
                showLowConfidenceDot = true,
                lastStablePosture = null,
                unclearReason = unclearReason,
                isViewLost = false,
                consecutiveInvalid = consecutiveInvalid
            )
        }

        val reasonText = unclearReason?.takeIf { it.isNotBlank() } ?: defaultReasonFor(observation)
        return DisplayPostureSnapshot(
            mainPosture = careStablePosture,
            nowSeeingPosture = Posture.UNCLEAR,
            nowSeeingLabel = "Unclear — $reasonText",
            isDimmedLowConfidence = false,
            showLowConfidenceDot = false,
            lastStablePosture = careStablePosture.takeIf { it.isValid },
            unclearReason = reasonText,
            isViewLost = false,
            consecutiveInvalid = consecutiveInvalid
        )
    }

    private fun defaultReasonFor(observation: PostureObservation): String = when (observation.posture) {
        Posture.NO_PERSON -> "No person in bed"
        else -> PostureStabilizer.REASON_COVERED_OR_UNSTEADY
    }

    private fun labelFor(posture: Posture): String = when (posture) {
        Posture.SUPINE -> "Back"
        Posture.LEFT_SIDE -> "Left"
        Posture.RIGHT_SIDE -> "Right"
        Posture.SIDE -> "Side"
        Posture.UNCLEAR -> "Unclear"
        Posture.NO_PERSON -> "No person"
    }
}
