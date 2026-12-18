package karvat.app.data

import karvat.core.care.CareConfig
import karvat.core.care.CareEngine
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class EngineStateMapperTest {

    private val carePlan = CarePlan(
        patientAlias = "Bed-7",
        intervalMin = 120,
        graceMin = 15,
        demoMode = false
    )

    @Test
    fun `persisted state round-trip preserves dueAt and posture when rebuilding CareEngine`() {
        val originalClock = FakeClock(start = 100_000L)
        val originalEngine = CareEngine(originalClock, carePlan)
        originalEngine.start(Posture.LEFT_SIDE)
        originalClock.advance(30 * CareConfig.MS_PER_MINUTE)
        originalEngine.onTick()

        val saved = originalEngine.state.value.toPersistedState()!!
        val expectedDueAt = originalEngine.state.value.dueAt

        // Simulate app restart 20 minutes later.
        val restartClock = FakeClock(start = 100_000L + 50 * CareConfig.MS_PER_MINUTE)
        val restoredState = saved.toRestoredCareState(carePlan)
        val restoredEngine = CareEngine(restartClock, carePlan, initialState = restoredState)

        assertEquals(expectedDueAt, restoredEngine.state.value.dueAt)
        assertEquals(100_000L, restoredEngine.state.value.lastConfirmedAt)
        assertEquals(Posture.LEFT_SIDE, restoredEngine.state.value.currentPosture)
        assertEquals(CareStateType.MONITORING, restoredEngine.state.value.type)
    }

    @Test
    fun `SETUP state is not persisted and CHANGE_DETECTED restores safely to MONITORING or DUE`() {
        val setup = CareState(type = CareStateType.SETUP)
        assertNull(setup.toPersistedState())

        val pendingChangeWhileDue = CareState(
            type = CareStateType.CHANGE_DETECTED,
            currentPosture = Posture.SUPINE,
            detectedPosture = Posture.RIGHT_SIDE,
            lastConfirmedAt = 10_000L,
            dueAt = 40_000L,
            alertLevel = 2,
            snoozedUntil = 55_000L,
            demoMode = true
        )

        val persisted = pendingChangeWhileDue.toPersistedState()!!
        assertEquals(CareStateType.DUE, persisted.type)
        assertEquals(2, persisted.alertLevel)
        assertEquals(55_000L, persisted.snoozedUntil)
    }
}
