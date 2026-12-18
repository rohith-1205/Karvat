package karvat.core.temporal

import karvat.core.model.Posture

/** Tracks the active posture segment and how long the patient has been in it. */
class SegmentTracker(
    initialPosture: Posture = Posture.UNCLEAR,
    initialStartedAtMs: Long = 0L
) {
    var currentPosture: Posture = initialPosture
        private set

    var startedAtMs: Long = initialStartedAtMs
        private set

    /** Starts a new posture segment at [atMs]. */
    fun update(posture: Posture, atMs: Long) {
        currentPosture = posture
        startedAtMs = atMs
    }

    /** Elapsed milliseconds in [currentPosture] as of [nowMs]. */
    fun timeInPosition(nowMs: Long): Long = (nowMs - startedAtMs).coerceAtLeast(0L)
}
