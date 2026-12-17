package karvat.app.camera

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FrameThrottlerTest {

    @Test
    fun `first frame is always processed`() {
        assertTrue(shouldProcessFrame(lastProcessedMs = null, nowMs = 0L, intervalMs = 1000L))
        assertTrue(shouldProcessFrame(lastProcessedMs = null, nowMs = 500L, intervalMs = 5000L))
    }

    @Test
    fun `frame before interval is rejected`() {
        assertFalse(shouldProcessFrame(lastProcessedMs = 1000L, nowMs = 1999L, intervalMs = 1000L))
    }

    @Test
    fun `frame at exact interval boundary is processed`() {
        assertTrue(shouldProcessFrame(lastProcessedMs = 1000L, nowMs = 2000L, intervalMs = 1000L))
    }

    @Test
    fun `stateful throttler respects updated interval`() {
        val throttler = FrameThrottler(initialIntervalMs = 1000L)
        assertTrue(throttler.shouldProcess(1000L))
        assertFalse(throttler.shouldProcess(1500L))
        assertTrue(throttler.shouldProcess(2000L))

        throttler.setIntervalMs(5000L)
        assertFalse(throttler.shouldProcess(4000L))
        assertTrue(throttler.shouldProcess(7000L))
    }
}
