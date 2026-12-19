package karvat.app.debug

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrialMetricsTest {

    @Test
    fun `computeV3LatencyMs computes positive latency and rejects backward clock`() {
        assertEquals(12_500L, TrialMetrics.computeV3LatencyMs(100_000L, 112_500L))
        assertNull(TrialMetrics.computeV3LatencyMs(100_000L, 99_000L))
    }

    @Test
    fun `isV3TimedOut triggers at 60 s`() {
        assertFalse(TrialMetrics.isV3TimedOut(1_000L, 60_999L, 60_000L))
        assertTrue(TrialMetrics.isV3TimedOut(1_000L, 61_000L, 60_000L))
    }

    @Test
    fun `didClockReset flags any change to lastConfirmedAt`() {
        assertFalse(TrialMetrics.didClockReset(50_000L, 50_000L))
        assertTrue(TrialMetrics.didClockReset(50_000L, 80_000L))
    }
}
