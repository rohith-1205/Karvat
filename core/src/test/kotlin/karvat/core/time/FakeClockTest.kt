package karvat.core.time

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FakeClockTest {
    @Test
    fun `defaults to zero and advances monotonically`() {
        val clock = FakeClock()

        assertEquals(0L, clock.now())
        clock.advance(1_000L)
        assertEquals(1_000L, clock.now())
        clock.advance(500L)
        assertEquals(1_500L, clock.now())
    }

    @Test
    fun `respects initial start time and zero advance`() {
        val clock = FakeClock(start = 42_000L)

        clock.advance(0L)
        assertEquals(42_000L, clock.now())
    }

    @Test
    fun `rejects negative time advance`() {
        val clock = FakeClock(start = 1_000L)

        assertThrows(IllegalArgumentException::class.java) {
            clock.advance(-1L)
        }
        assertEquals(1_000L, clock.now())
    }
}
