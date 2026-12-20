package karvat.core.report

import karvat.core.care.Evidence
import karvat.core.model.Posture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CareReportBuilderTest {

    private val basePlan = ReportCarePlan(
        patientAlias = "Amma",
        intervalMin = 120,
        graceMin = 15,
        demoMode = false,
        rotationOrder = listOf(Posture.SUPINE, Posture.LEFT_SIDE, Posture.RIGHT_SIDE)
    )

    @Test
    fun `builds counts on-time percent longest stretch missed reminders and isolates patient`() {
        val h = 60 * 60_000L
        val events = listOf(
            // Active patient P1 turns
            ReportInputEvent(1, "P1", "TURN_RECORDED", Evidence.VERIFIED.name, "SUPINE", "LEFT_SIDE", 1 * h, 1 * h, 1 * h, true),
            ReportInputEvent(2, "P1", "TURN_RECORDED", Evidence.CAREGIVER_ONLY.name, "LEFT_SIDE", "RIGHT_SIDE", 3 * h, 3 * h, 3 * h, true),
            ReportInputEvent(3, "P1", "TURN_RECORDED", Evidence.AUTO_DETECTED.name, "RIGHT_SIDE", "SUPINE", 6 * h, 6 * h, 5 * h, false),
            ReportInputEvent(4, "P1", "TURN_RECORDED", Evidence.MISSED.name, "SUPINE", "LEFT_SIDE", 8 * h, null, 8 * h, false),
            // Out-of-period event for P1 (excluded)
            ReportInputEvent(5, "P1", "TURN_RECORDED", Evidence.VERIFIED.name, "SUPINE", "LEFT_SIDE", 30 * h, 30 * h, 30 * h, true),
            // Another patient P2 (must NEVER leak into P1 report)
            ReportInputEvent(6, "P2", "TURN_RECORDED", Evidence.VERIFIED.name, "SUPINE", "RIGHT_SIDE", 2 * h, 2 * h, 2 * h, true)
        )
        val alerts = listOf(
            ReportInputAlert(1, "P1", 3 * h, 3 * h, 1, 3 * h),
            ReportInputAlert(2, "P1", 5 * h, 5 * h, 2, null),
            ReportInputAlert(3, "P2", 2 * h, 2 * h, 1, null)
        )
        val minutes = listOf(
            ReportInputMinute("P1", 1 * h, nSupine = 6, nLeft = 6, nRight = 0, nSide = 0, nUnclear = 0, nNone = 0),
            ReportInputMinute("P2", 1 * h, nSupine = 12, nLeft = 0, nRight = 0, nSide = 0, nUnclear = 0, nNone = 0)
        )

        val report = CareReportBuilder.build(
            patientId = "P1",
            carePlan = basePlan,
            hidePatientName = false,
            periodStartMs = 0L,
            periodEndMs = 12 * h,
            createdAtMs = 12 * h,
            events = events,
            alerts = alerts,
            minutes = minutes
        )

        assertFalse(report.isEmpty)
        assertNull(report.emptyMessage)
        assertEquals(3, report.summary.turnsTotal)
        assertEquals(1, report.summary.turnsVerified)
        assertEquals(1, report.summary.turnsCaregiverOnly)
        assertEquals(1, report.summary.turnsAutomatic)
        assertEquals(2, report.summary.remindersGiven)
        assertEquals(1, report.summary.remindersMissed)
        assertEquals(50, report.summary.onTimePercent) // 2 on time out of 4 due slots
        assertEquals(3 * h, report.summary.longestPositionMs) // 3h -> 6h stretch
        assertEquals(30_000L, report.summary.timePerPostureMs[Posture.SUPINE])
        assertEquals(30_000L, report.summary.timePerPostureMs[Posture.LEFT_SIDE])
        assertEquals(4, report.timelineRows.size)
    }

    @Test
    fun `empty period returns friendly No data in this period message`() {
        val report = CareReportBuilder.build(
            patientId = "P1",
            carePlan = basePlan,
            hidePatientName = true,
            periodStartMs = 0L,
            periodEndMs = 10_000L,
            createdAtMs = 10_000L,
            events = emptyList(),
            alerts = emptyList(),
            minutes = emptyList()
        )

        assertTrue(report.isEmpty)
        assertEquals("No data in this period", report.emptyMessage)
        assertEquals("Patient", report.displayAlias)
    }

    @Test
    fun `sanitizes unsafe filename characters cleanly`() {
        assertEquals(
            "Karvat_Report_Amma_Bed_2_2026-12-20.pdf",
            CareReportBuilder.sanitizeReportFileName("Amma / Bed #2!", "2026-12-20", "pdf")
        )
        assertEquals(
            "Karvat_Report_Patient_2026-12-20.csv",
            CareReportBuilder.sanitizeReportFileName("   ", "2026-12-20", ".CSV")
        )
    }

    @Test
    fun `paginates timeline rows with separate first and continuation capacities`() {
        val rows = (1..25).toList()
        val pages = CareReportBuilder.paginateRows(rows, firstPageCapacity = 10, continuationPageCapacity = 12)

        assertEquals(3, pages.size)
        assertEquals((1..10).toList(), pages[0])
        assertEquals((11..22).toList(), pages[1])
        assertEquals((23..25).toList(), pages[2])
        assertTrue(CareReportBuilder.paginateRows(emptyList<Int>(), 10, 12).isEmpty())
    }
}
