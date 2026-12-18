package karvat.core.temporal

import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TemporalTrackersTest {

    @Test
    fun `debouncer ignores invalid frames and requires quorum plus hold duration`() {
        val debouncer = Debouncer(n = 5, k = 4, holdMs = 10_000L)

        // 3 LEFT_SIDE frames are below quorum 4.
        assertNull(debouncer.offer(obs(Posture.LEFT_SIDE, 1_000L)))
        assertNull(debouncer.offer(obs(Posture.LEFT_SIDE, 2_000L)))
        assertNull(debouncer.offer(obs(Posture.LEFT_SIDE, 3_000L)))

        // Invalid frames do not vote and do not pollute the valid window.
        assertNull(debouncer.offer(obs(Posture.UNCLEAR, 4_000L)))
        assertNull(debouncer.offer(obs(Posture.NO_PERSON, 5_000L)))

        // 4th LEFT_SIDE makes LEFT_SIDE the candidate at t=6000; hold timer starts here.
        assertNull(debouncer.offer(obs(Posture.LEFT_SIDE, 6_000L)))
        assertNull(debouncer.offer(obs(Posture.LEFT_SIDE, 15_999L)))
        assertEquals(Posture.LEFT_SIDE, debouncer.offer(obs(Posture.LEFT_SIDE, 16_000L)))
    }

    @Test
    fun `unclearTracker emits VIEW_LOST after limit and VIEW_RESTORED when valid stable posture returns`() {
        val tracker = UnclearTracker(windowSize = 5, ratio = 0.6f, limitMs = 20_000L)

        assertEquals(UnclearSignal.NONE, tracker.offer(obs(Posture.UNCLEAR, 0L)))
        assertEquals(UnclearSignal.NONE, tracker.offer(obs(Posture.UNCLEAR, 20_000L)))
        // Strictly > limitMs (20_001 - 0 > 20_000) triggers VIEW_LOST.
        assertEquals(UnclearSignal.VIEW_LOST, tracker.offer(obs(Posture.UNCLEAR, 20_001L)))

        // Valid observations drop invalid ratio below 60%, then stable posture restores view.
        assertEquals(UnclearSignal.NONE, tracker.offer(obs(Posture.SUPINE, 25_000L), stablePosture = null))
        assertEquals(UnclearSignal.NONE, tracker.offer(obs(Posture.SUPINE, 26_000L), stablePosture = null))
        assertEquals(
            UnclearSignal.VIEW_RESTORED,
            tracker.offer(obs(Posture.SUPINE, 27_000L), stablePosture = Posture.SUPINE)
        )
    }

    @Test
    fun `segmentTracker tracks current posture and elapsed time`() {
        val tracker = SegmentTracker(initialPosture = Posture.SUPINE, initialStartedAtMs = 1_000L)
        assertEquals(Posture.SUPINE, tracker.currentPosture)
        assertEquals(4_000L, tracker.timeInPosition(5_000L))

        tracker.update(Posture.RIGHT_SIDE, 5_000L)
        assertEquals(Posture.RIGHT_SIDE, tracker.currentPosture)
        assertEquals(2_500L, tracker.timeInPosition(7_500L))
    }

    private fun obs(posture: Posture, timeMs: Long): PostureObservation = PostureObservation(
        timeMs = timeMs,
        posture = posture,
        confidence = if (posture.isValid) 0.9f else 0f,
        quality = if (posture.isValid) Quality.OK else Quality.LOW_VISIBILITY,
        inferenceMs = 10,
        backend = "CPU"
    )
}
