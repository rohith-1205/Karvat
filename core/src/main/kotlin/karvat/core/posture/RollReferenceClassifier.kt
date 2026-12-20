package karvat.core.posture

import karvat.core.model.Posture
import karvat.core.model.Quality
import kotlin.math.abs

/** Output of [RollReferenceClassifier], including nearest-reference distances for debugging. */
data class RollRefDecision(
    val posture: Posture,
    val confidence: Float,
    val quality: Quality,
    val suggestedSide: Posture?,
    val reason: String?,
    val nearestRefName: String?,
    val distSupineDeg: Float,
    val distLeftDeg: Float?,
    val distRightDeg: Float?
)

/**
 * Single shared nearest-reference roll classifier used by both [PostureStabilizer] (on the
 * circular medoid) and [RuleClassifier] (per frame).
 *
 * Comparing circular distance against each recorded patient reference handles asymmetric phone
 * angles (e.g. left at +70°, right at −105°) without assuming mirror symmetry.
 */
object RollReferenceClassifier {

    /** Circular distance in degrees [0..180] between two angles. */
    fun circularDistanceDeg(aDeg: Float, bDeg: Float): Float =
        abs(CircularStats.normalizeAngleDeg(aDeg - bDeg))

    /**
     * Classifies [rollDeg] against `{SUPINE: 0°, LEFT: leftRefDeg, RIGHT: rightRefDeg}`.
     *
     * Rules:
     * - Best wins if `d_best <= REF_MAX_DIST_DEG (40°)` AND `(d_second - d_best) >= REF_MARGIN_DEG (20°)`.
     * - Confidence = `clamp(1 - d_best / REF_MAX_DIST_DEG, 0.5, 0.95)`.
     * - Otherwise keep [previousStableClass] if its distance is `<= REF_HOLD_DIST_DEG (55°)`
     *   (hysteresis, lower confidence), else `UNCLEAR`.
     * - When [reportLeftRight] is false, `LEFT_SIDE` / `RIGHT_SIDE` are emitted as `SIDE` while
     *   still populating `suggestedSide`.
     */
    fun classify(
        rollDeg: Float,
        leftRefDeg: Float?,
        rightRefDeg: Float?,
        reportLeftRight: Boolean,
        previousStableClass: Posture? = null
    ): RollRefDecision {
        val distSupine = circularDistanceDeg(rollDeg, 0f)
        val distLeft = leftRefDeg?.let { circularDistanceDeg(rollDeg, it) }
        val distRight = rightRefDeg?.let { circularDistanceDeg(rollDeg, it) }

        val candidates = buildList {
            add(Posture.SUPINE to distSupine)
            if (distLeft != null) add(Posture.LEFT_SIDE to distLeft)
            if (distRight != null) add(Posture.RIGHT_SIDE to distRight)
        }.sortedBy { it.second }

        val best = candidates.first()
        val secondDist = candidates.getOrNull(1)?.second ?: Float.POSITIVE_INFINITY
        val margin = secondDist - best.second
        val nearestName = refLabel(best.first)

        if (best.second <= PostureConfig.REF_MAX_DIST_DEG && margin >= PostureConfig.REF_MARGIN_DEG) {
            val confidence = (1f - best.second / PostureConfig.REF_MAX_DIST_DEG).coerceIn(0.5f, 0.95f)
            return decisionFor(
                winner = best.first,
                confidence = confidence,
                reportLeftRight = reportLeftRight,
                nearestName = nearestName,
                distSupine = distSupine,
                distLeft = distLeft,
                distRight = distRight
            )
        }

        // Hysteresis: hold the previous valid class while still reasonably close to its reference.
        if (previousStableClass != null) {
            val prevDist = candidates.firstOrNull { it.first == previousStableClass }?.second
            if (prevDist != null && prevDist <= PostureConfig.REF_HOLD_DIST_DEG) {
                return decisionFor(
                    winner = previousStableClass,
                    confidence = HYSTERESIS_CONFIDENCE,
                    reportLeftRight = reportLeftRight,
                    nearestName = nearestName,
                    distSupine = distSupine,
                    distLeft = distLeft,
                    distRight = distRight
                )
            }
        }

        val reason = if (best.second > PostureConfig.REF_HOLD_DIST_DEG) {
            PostureStabilizer.REASON_COVERED_OR_UNSTEADY
        } else {
            PostureStabilizer.REASON_BETWEEN_POSITIONS
        }
        return RollRefDecision(
            posture = Posture.UNCLEAR,
            confidence = 0f,
            quality = Quality.LOW_CONFIDENCE,
            suggestedSide = null,
            reason = reason,
            nearestRefName = nearestName,
            distSupineDeg = distSupine,
            distLeftDeg = distLeft,
            distRightDeg = distRight
        )
    }

    private fun decisionFor(
        winner: Posture,
        confidence: Float,
        reportLeftRight: Boolean,
        nearestName: String,
        distSupine: Float,
        distLeft: Float?,
        distRight: Float?
    ): RollRefDecision = when (winner) {
        Posture.SUPINE -> RollRefDecision(
            posture = Posture.SUPINE,
            confidence = confidence,
            quality = Quality.OK,
            suggestedSide = null,
            reason = null,
            nearestRefName = nearestName,
            distSupineDeg = distSupine,
            distLeftDeg = distLeft,
            distRightDeg = distRight
        )
        Posture.LEFT_SIDE, Posture.RIGHT_SIDE -> RollRefDecision(
            posture = if (reportLeftRight) winner else Posture.SIDE,
            confidence = confidence,
            quality = Quality.OK,
            suggestedSide = winner,
            reason = null,
            nearestRefName = nearestName,
            distSupineDeg = distSupine,
            distLeftDeg = distLeft,
            distRightDeg = distRight
        )
        else -> RollRefDecision(
            posture = Posture.UNCLEAR,
            confidence = 0f,
            quality = Quality.LOW_CONFIDENCE,
            suggestedSide = null,
            reason = PostureStabilizer.REASON_COVERED_OR_UNSTEADY,
            nearestRefName = nearestName,
            distSupineDeg = distSupine,
            distLeftDeg = distLeft,
            distRightDeg = distRight
        )
    }

    private fun refLabel(posture: Posture): String = when (posture) {
        Posture.SUPINE -> "BACK"
        Posture.LEFT_SIDE -> "LEFT"
        Posture.RIGHT_SIDE -> "RIGHT"
        else -> posture.name
    }

    private const val HYSTERESIS_CONFIDENCE = 0.60f
}
