package karvat.app.data

import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ObservationAggregatorTest {

    @Test
    fun `aggregates observations into per-minute summaries with median inferenceMs`() {
        val agg = ObservationAggregator(sessionId = "sess-1")
        val min1 = 60_000L
        val min2 = 120_000L

        assertNull(agg.add(obs(min1 + 1_000L, Posture.SUPINE, 0.90f, 10)))
        assertNull(agg.add(obs(min1 + 2_000L, Posture.SUPINE, 0.80f, 30)))
        assertNull(agg.add(obs(min1 + 3_000L, Posture.UNCLEAR, 0.40f, 20)))

        // Crossing into minute 2 emits the completed minute 1 summary.
        val completedMin1 = agg.add(obs(min2 + 500L, Posture.LEFT_SIDE, 0.95f, 15))
        assertNotNull(completedMin1)
        assertEquals("sess-1", completedMin1!!.sessionId)
        assertEquals(min1, completedMin1.minuteStart)
        assertEquals(2, completedMin1.nSupine)
        assertEquals(1, completedMin1.nUnclear)
        assertEquals(0, completedMin1.nLeft)
        assertEquals(20, completedMin1.p50InferenceMs)
        assertEquals(0.70f, completedMin1.meanConfidence, 1e-4f)

        val flushedMin2 = agg.flush()
        assertNotNull(flushedMin2)
        assertEquals(min2, flushedMin2!!.minuteStart)
        assertEquals(1, flushedMin2.nLeft)
        assertEquals(15, flushedMin2.p50InferenceMs)
        assertNull(agg.flush())
    }

    private fun obs(
        timeMs: Long,
        posture: Posture,
        confidence: Float,
        inferenceMs: Int
    ): PostureObservation = PostureObservation(
        timeMs = timeMs,
        posture = posture,
        confidence = confidence,
        quality = if (posture.isValid) Quality.OK else Quality.LOW_VISIBILITY,
        inferenceMs = inferenceMs,
        backend = "CPU"
    )
}
