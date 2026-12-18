package karvat.app.data

import karvat.core.care.Evidence
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HistorySummaryTest {

    @Test
    fun `summary deduplicates late turn against missed window and computes adherence and unclear count`() {
        val events = listOf(
            turnEvent(id = 1, evidence = Evidence.VERIFIED, from = "SUPINE", to = "LEFT_SIDE", at = 100_000L, dueAt = 100_000L, onTime = true),
            turnEvent(id = 2, evidence = Evidence.MISSED, from = "LEFT_SIDE", to = "LEFT_SIDE", at = 216_000L, dueAt = 200_000L, onTime = false),
            turnEvent(id = 3, evidence = Evidence.VERIFIED, from = "LEFT_SIDE", to = "RIGHT_SIDE", at = 220_000L, dueAt = 200_000L, onTime = false),
            CareEventEntity(
                id = 4,
                sessionId = "s1",
                type = "VIEW_LOST",
                evidence = null,
                fromPosture = null,
                toPosture = null,
                detectedAt = 250_000L,
                confirmedAt = null,
                dueAt = 300_000L,
                onTime = null
            )
        )
        val alerts = listOf(
            AlertEntity(id = 1, sessionId = "s1", dueAt = 200_000L, firedAt = 200_000L, level = 1, ackAt = 220_000L, snoozedUntil = null)
        )

        val summary = computeHistorySummary(events, nowMs = 260_000L)
        assertEquals(2, summary.turnsDue)
        assertEquals(1, summary.turnsOnTime)
        assertEquals(50, summary.adherencePercent)
        assertEquals(120_000L, summary.longestPositionMs)
        assertEquals(1, summary.unclearPeriods)

        val timeline = buildHistoryTimeline(events, alerts)
        assertEquals(4, timeline.size)
        assertEquals(220_000L, timeline.first().timestampMs)
        assertEquals(100_000L, timeline.last().timestampMs)
    }

    private fun turnEvent(
        id: Long,
        evidence: Evidence,
        from: String,
        to: String,
        at: Long,
        dueAt: Long,
        onTime: Boolean
    ): CareEventEntity = CareEventEntity(
        id = id,
        sessionId = "s1",
        type = "TURN_RECORDED",
        evidence = evidence.name,
        fromPosture = from,
        toPosture = to,
        detectedAt = at,
        confirmedAt = if (evidence == Evidence.VERIFIED || evidence == Evidence.CAREGIVER_ONLY) at else null,
        dueAt = dueAt,
        onTime = onTime
    )
}
