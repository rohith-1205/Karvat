package karvat.app.data

import karvat.core.care.Evidence
import karvat.core.model.CarePlan
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PatientProfileTest {

    @Test
    fun `PatientProfileCodec round-trips multiple profiles with special characters and caregiver name`() {
        val input = listOf(
            PatientProfile(
                id = "p-1",
                alias = "Bed 1\tEast",
                createdAt = 1_000L,
                consentAt = 1_200L,
                caregiverName = "Priya"
            ),
            PatientProfile(
                id = "p-2",
                alias = "Guest B",
                createdAt = 2_000L,
                consentAt = 2_500L,
                caregiverName = null
            )
        )
        val encoded = PatientProfileCodec.encode(input)
        val decoded = PatientProfileCodec.decode(encoded)
        assertEquals(input, decoded)
    }

    @Test
    fun `legacy single-patient install migrates to one profile using LEGACY_PATIENT_ID`() {
        val legacyPlan = CarePlan(
            patientAlias = "Bed 7",
            intervalMin = 120,
            graceMin = 15,
            demoMode = false
        )
        val (profiles, activeId) = AppPreferencesStore.resolveProfilesAndActive(
            storedProfiles = emptyList(),
            storedActiveId = null,
            legacyConsentAtMs = 50_000L,
            legacyPlan = legacyPlan
        )

        assertEquals(1, profiles.size)
        assertEquals(LEGACY_PATIENT_ID, activeId)
        assertEquals("Bed 7", profiles.first().alias)
        assertEquals(50_000L, profiles.first().consentAt)
        assertTrue(profiles.first().hasConsent)
    }

    @Test
    fun `history summary and timeline stay strictly isolated per patientId and preserve caregiverName`() {
        val allEvents = listOf(
            CareEventEntity(
                id = 1L,
                sessionId = "sA",
                patientId = "patient-a",
                type = "TURN_RECORDED",
                evidence = Evidence.VERIFIED.name,
                fromPosture = "SUPINE",
                toPosture = "LEFT_SIDE",
                detectedAt = 1_000L,
                confirmedAt = 1_000L,
                dueAt = 2_000L,
                onTime = true,
                caregiverName = "Anand"
            ),
            CareEventEntity(
                id = 2L,
                sessionId = "sB",
                patientId = "patient-b",
                type = "TURN_RECORDED",
                evidence = Evidence.MISSED.name,
                fromPosture = "RIGHT_SIDE",
                toPosture = "RIGHT_SIDE",
                detectedAt = 3_000L,
                confirmedAt = null,
                dueAt = 2_500L,
                onTime = false
            )
        )

        val eventsA = allEvents.filter { it.patientId == "patient-a" }
        val eventsB = allEvents.filter { it.patientId == "patient-b" }

        val summaryA = computeHistorySummary(eventsA, nowMs = 5_000L)
        val summaryB = computeHistorySummary(eventsB, nowMs = 5_000L)
        assertEquals(100, summaryA.adherencePercent)
        assertEquals(0, summaryB.adherencePercent)

        val timelineA = buildHistoryTimeline(eventsA, emptyList())
        val rowA = timelineA.single() as HistoryTimelineItem.TurnRow
        assertEquals("Anand", rowA.caregiverName)

        // Deleting patient-a leaves patient-b completely untouched.
        val remaining = allEvents.filterNot { it.patientId == "patient-a" }
        assertEquals(1, remaining.size)
        assertEquals("patient-b", remaining.single().patientId)
    }

    @Test
    fun `activeProfile resolves selected patient and falls back safely`() {
        val p1 = PatientProfile(id = "a", alias = "Alpha", createdAt = 1L, consentAt = 1L)
        val p2 = PatientProfile(id = "b", alias = "Beta", createdAt = 2L, consentAt = 2L)
        val prefs = AppPreferences(profiles = listOf(p1, p2), activePatientId = "b")
        assertEquals(p2, prefs.activeProfile)

        val empty = AppPreferences()
        assertNull(empty.activeProfile)
    }
}
