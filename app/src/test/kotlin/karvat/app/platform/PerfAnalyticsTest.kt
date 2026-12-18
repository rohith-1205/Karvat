package karvat.app.platform

import karvat.core.care.ThermalLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PerfAnalyticsTest {

    @Test
    fun `battery drain returns ChargingNotValid when any sample was charging`() {
        val samples = listOf(
            PerfSamplePoint(0L, 80, false, 31.0f, ThermalLevel.NONE),
            PerfSamplePoint(30 * 60_000L, 82, true, 33.5f, ThermalLevel.LIGHT)
        )

        val result = PerfAnalytics.computeBatteryDrain(samples)
        assertTrue(result is DrainResult.ChargingNotValid)
        assertEquals("Not valid — phone was charging", result.displayText())
    }

    @Test
    fun `battery drain computes percentage points per hour over non-charging window`() {
        val samples = listOf(
            PerfSamplePoint(0L, 90, false, 30.0f, ThermalLevel.NONE),
            PerfSamplePoint(30 * 60_000L, 86, false, 31.5f, ThermalLevel.NONE),
            PerfSamplePoint(60 * 60_000L, 82, false, 32.0f, ThermalLevel.LIGHT)
        )

        val result = PerfAnalytics.computeBatteryDrain(samples)
        assertTrue(result is DrainResult.Valid)
        assertEquals(8.0f, (result as DrainResult.Valid).ppPerHour, 0.01f)
    }

    @Test
    fun `percentiles compute p50 and p95 accurately`() {
        val values = (1..100).toList()
        assertEquals(50, PerfAnalytics.percentile(values, 50))
        assertEquals(95, PerfAnalytics.percentile(values, 95))
        assertEquals(0, PerfAnalytics.percentile(emptyList(), 95))
    }
}
