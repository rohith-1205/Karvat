package karvat.core.temporal

import karvat.core.model.Posture
import karvat.core.model.PostureObservation

/**
 * Temporal sliding-window debouncer requiring [k] of the last [n] valid observations
 * to agree and stay the candidate posture for at least [holdMs] before confirming a change.
 * Invalid observations (UNCLEAR, NO_PERSON) never vote and never enter the window.
 */
class Debouncer(
    private val n: Int = 5,
    private val k: Int = 4,
    private val holdMs: Long
) {
    init {
        require(n > 0) { "Window size n must be positive, got $n" }
        require(k in 1..n) { "Quorum k ($k) must be within 1..$n" }
        require(holdMs >= 0L) { "holdMs must be non-negative, got $holdMs" }
    }

    private val validWindow = ArrayDeque<Posture>(n)
    private var candidatePosture: Posture? = null
    private var candidateSinceMs: Long? = null

    /** Offers one observation using [PostureObservation.timeMs] and returns a stable posture or null. */
    fun offer(o: PostureObservation): Posture? {
        if (!o.posture.isValid) {
            return null
        }

        if (validWindow.size == n) {
            validWindow.removeFirst()
        }
        validWindow.addLast(o.posture)

        val nextCandidate = findQuorumCandidate()
        if (nextCandidate == null) {
            candidatePosture = null
            candidateSinceMs = null
            return null
        }

        if (nextCandidate != candidatePosture) {
            candidatePosture = nextCandidate
            candidateSinceMs = o.timeMs
            return if (holdMs == 0L) nextCandidate else null
        }

        val since = candidateSinceMs ?: o.timeMs
        return if (o.timeMs - since >= holdMs) nextCandidate else null
    }

    /** Current quorum candidate posture (if any), available before [holdMs] finishes. */
    fun currentCandidate(): Posture? = candidatePosture

    /** Elapsed milliseconds the current quorum candidate has held uninterrupted as of [nowMs]. */
    fun candidateDurationMs(nowMs: Long): Long {
        val since = candidateSinceMs ?: return 0L
        return (nowMs - since).coerceAtLeast(0L)
    }

    /** Clears accumulated votes and hold timing. */
    fun reset() {
        validWindow.clear()
        candidatePosture = null
        candidateSinceMs = null
    }

    private fun findQuorumCandidate(): Posture? {
        val counts = validWindow.groupingBy { it }.eachCount()
        val current = candidatePosture
        if (current != null && (counts[current] ?: 0) >= k) {
            return current
        }
        return counts.entries.firstOrNull { it.value >= k }?.key
    }
}
