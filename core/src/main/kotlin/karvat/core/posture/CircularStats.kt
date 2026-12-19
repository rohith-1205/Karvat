package karvat.core.posture

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Circular statistics for roll angles in degrees, safe across the -180/+180 wrap-around seam.
 * Every returned angle is normalized to [-180..+180].
 */
object CircularStats {

    /** Normalizes any angle in degrees into (-180..+180], avoiding -0.0f. */
    fun normalizeAngleDeg(angleDeg: Float): Float {
        var wrapped = angleDeg % FULL_CIRCLE_DEG
        if (wrapped > HALF_CIRCLE_DEG) wrapped -= FULL_CIRCLE_DEG
        if (wrapped <= -HALF_CIRCLE_DEG) wrapped += FULL_CIRCLE_DEG
        return if (wrapped == 0f) 0f else wrapped
    }

    /** Returns the absolute shortest angular distance in degrees [0..180] between two angles. */
    fun shortestAngularDistanceDeg(aDeg: Float, bDeg: Float): Float =
        abs(normalizeAngleDeg(aDeg - bDeg))

    /**
     * Circular median implemented as the circular medoid: the buffered angle with the smallest
     * sum of absolute shortest angular distances to all other buffered angles.
     */
    fun circularMedoidDeg(anglesDeg: List<Float>): Float? {
        if (anglesDeg.isEmpty()) return null
        val normalized = anglesDeg.map(::normalizeAngleDeg)
        var bestAngle = normalized[0]
        var bestSum = Float.POSITIVE_INFINITY

        for (candidate in normalized) {
            var sum = 0f
            for (other in normalized) {
                sum += shortestAngularDistanceDeg(candidate, other)
            }
            if (sum < bestSum) {
                bestSum = sum
                bestAngle = candidate
            }
        }
        return bestAngle
    }

    /**
     * Circular standard deviation in degrees: `sqrt(-2 * ln(R)) * (180 / pi)`,
     * where `R` is the length of the mean unit vector `(cos θ, sin θ)`.
     */
    fun circularStdDevDeg(anglesDeg: List<Float>): Float? {
        if (anglesDeg.isEmpty()) return null
        var sumCos = 0.0
        var sumSin = 0.0
        for (deg in anglesDeg) {
            val rad = deg.toDouble() * DEG_TO_RAD
            sumCos += cos(rad)
            sumSin += sin(rad)
        }
        val count = anglesDeg.size.toDouble()
        val meanCos = sumCos / count
        val meanSin = sumSin / count
        val resultantLength = sqrt(meanCos * meanCos + meanSin * meanSin)

        // Clamp against floating-point overshoot > 1.0 which would make ln(R) positive.
        if (resultantLength >= 1.0 - RESULTANT_EPSILON) return 0f
        val safeR = resultantLength.coerceAtLeast(MIN_RESULTANT_FOR_LOG)
        return (sqrt(-2.0 * ln(safeR)) * RAD_TO_DEG).toFloat()
    }

    private const val FULL_CIRCLE_DEG = 360f
    private const val HALF_CIRCLE_DEG = 180f
    private const val DEG_TO_RAD = PI / 180.0
    private const val RAD_TO_DEG = 180.0 / PI
    private const val RESULTANT_EPSILON = 1e-12
    private const val MIN_RESULTANT_FOR_LOG = 1e-6
}
