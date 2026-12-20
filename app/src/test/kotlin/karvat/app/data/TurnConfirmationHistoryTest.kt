package karvat.app.data

import karvat.core.care.Evidence
import karvat.core.care.TurnConfirmationMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TurnConfirmationHistoryTest {

    @Test
    fun `default turn confirmation mode is ASK_CAREGIVER`() {
        val prefs = AppPreferences()
        assertEquals(TurnConfirmationMode.ASK_CAREGIVER, prefs.turnConfirmationMode)
    }

    @Test
    fun `AUTO_DETECTED counts in adherence and automaticTurns summary`() {
        val events = listOf(
            CareEventEntity(
                id = 1L,
                sessionId = "s1",
                type = "TURN_RECORDED",
                evidence = Evidence.VERIFIED.name,
                fromPosture = "SUPINE",
                toPosture = "LEFT_SIDE",
                detectedAt = 1_000L,
                confirmedAt = 1_000L,
                dueAt = 2_000L,
                onTime = true
            ),
            CareEventEntity(
                id = 2L,
                sessionId = "s1",
                type = "TURN_RECORDED",
                evidence = Evidence.AUTO_DETECTED.name,
                fromPosture = "LEFT_SIDE",
                toPosture = "SUPINE",
                detectedAt = 5_000L,
                confirmedAt = 5_000L,
                dueAt = 6_000L,
                onTime = true,
                previousDurationMs = 4_000L
            )
        )
        val summary = computeHistorySummary(events, nowMs = 8_000L)
        assertEquals(2, summary.turnsDue)
        assertEquals(2, summary.turnsOnTime)
        assertEquals(100, summary.adherencePercent)
        assertEquals(1, summary.automaticTurns)
    }

    @Test
    fun `pending CHANGE_DETECTED row appears in timeline with previousDurationMs`() {
        val events = listOf(
            CareEventEntity(
                id = 10L,
                sessionId = "s1",
                type = "CHANGE_DETECTED",
                evidence = null,
                fromPosture = "SUPINE",
                toPosture = "LEFT_SIDE",
                detectedAt = 10_000L,
                confirmedAt = null,
                dueAt = 20_000L,
                onTime = null,
                previousDurationMs = 7_080_000L
            )
        )
        val timeline = buildHistoryTimeline(events, emptyList())
        assertEquals(1, timeline.size)
        val row = timeline.first() as HistoryTimelineItem.TurnRow
        assertTrue(row.isPendingChange)
        assertEquals(7_080_000L, row.previousDurationMs)
        assertEquals("SUPINE", row.fromPosture)
        assertEquals("LEFT_SIDE", row.toPosture)
    }
}
