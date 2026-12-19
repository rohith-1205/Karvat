package karvat.core.temporal

import karvat.core.model.Posture
import karvat.core.model.PostureObservation

/** Signal emitted by [UnclearTracker] when camera visibility is lost or restored. */
enum class UnclearSignal {
    NONE,
    VIEW_LOST,
    VIEW_RESTORED
}

/**
 * Tracks recent observations to detect sustained unclear views.
 * Emits [UnclearSignal.VIEW_LOST] when >= [ratio] of recent observations are invalid
 * continuously for strictly more than [limitMs], and [UnclearSignal.VIEW_RESTORED]
 * once a valid stable posture returns.
 */
class UnclearTracker(
    private val windowSize: Int = 5,
    private val ratio: Float = 0.6f,
    private val limitMs: Long
) {
    init {
        require(windowSize > 0) { "windowSize must be positive, got $windowSize" }
        require(ratio in 0f..1f) { "ratio must be in 0..1, got $ratio" }
        require(limitMs >= 0L) { "limitMs must be non-negative, got $limitMs" }
    }

    private val invalidFlags = ArrayDeque<Boolean>(windowSize)
    private var invalidCount = 0
    private var highInvalidSinceMs: Long? = null

    var isViewLost: Boolean = false
        private set

    /**
     * Records [o] and optionally a debounced [stablePosture].
     * Uses [PostureObservation.timeMs] for all duration checks.
     */
    fun offer(o: PostureObservation, stablePosture: Posture? = null): UnclearSignal {
        val isInvalid = !o.posture.isValid
        if (invalidFlags.size == windowSize) {
            if (invalidFlags.removeFirst()) {
                invalidCount--
            }
        }
        invalidFlags.addLast(isInvalid)
        if (isInvalid) {
            invalidCount++
        }

        val isHighInvalid = invalidCount.toDouble() / invalidFlags.size >= ratio.toDouble() - RATIO_EPSILON

        if (isHighInvalid) {
            val startedAt = highInvalidSinceMs ?: o.timeMs.also { highInvalidSinceMs = it }
            if (!isViewLost && o.timeMs - startedAt > limitMs) {
                isViewLost = true
                return UnclearSignal.VIEW_LOST
            }
            return UnclearSignal.NONE
        }

        highInvalidSinceMs = null
        if (isViewLost && stablePosture != null && stablePosture.isValid) {
            isViewLost = false
            return UnclearSignal.VIEW_RESTORED
        }
        return UnclearSignal.NONE
    }

    /** Marks view as lost due to an external camera/thermal failure so valid frames trigger VIEW_RESTORED. */
    fun markViewLost() {
        invalidFlags.clear()
        invalidCount = 0
        highInvalidSinceMs = null
        isViewLost = true
    }

    /** Resets sliding window and lost-view state. */
    fun reset() {
        invalidFlags.clear()
        invalidCount = 0
        highInvalidSinceMs = null
        isViewLost = false
    }

    private companion object {
        const val RATIO_EPSILON = 1e-6
    }
}
