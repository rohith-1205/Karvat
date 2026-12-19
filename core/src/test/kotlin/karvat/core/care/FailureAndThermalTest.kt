package karvat.core.care

import karvat.core.Config
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FailureAndThermalTest {

    @Test
    fun `FailurePolicy maps every failure kind deterministically`() {
        val busy = FailurePolicy.decide(FailureKind.CAMERA_BUSY)
        assertTrue(busy.enterViewLost)
        assertEquals("Camera busy", busy.statusMessage)
        assertEquals(Config.CAMERA_RETRY_MS, busy.retryEveryMs)

        val disconnected = FailurePolicy.decide(FailureKind.CAMERA_DISCONNECTED)
        assertTrue(disconnected.enterViewLost)
        assertEquals("Camera unavailable", disconnected.statusMessage)
        assertEquals(Config.CAMERA_RETRY_MS, disconnected.retryEveryMs)

        val permission = FailurePolicy.decide(FailureKind.CAMERA_PERMISSION_MISSING)
        assertFalse(permission.enterViewLost)
        assertNull(permission.retryEveryMs)
        assertTrue(permission.speakOnce)
        assertEquals("Camera permission needed", permission.statusMessage)

        val gpu = FailurePolicy.decide(FailureKind.GPU_DELEGATE_FAILED)
        assertTrue(gpu.fallbackToCpu)
        assertFalse(gpu.enterViewLost)

        val thermal = FailurePolicy.decide(FailureKind.THERMAL_SEVERE_PLUS)
        assertTrue(thermal.enterViewLost)
        assertEquals("Paused: phone hot", thermal.statusMessage)
        assertEquals(Config.THERMAL_SEVERE_PAUSE_MS, thermal.pauseInferenceMs)
        assertTrue(thermal.speakOnce)

        val hidden = FailurePolicy.decide(FailureKind.APP_NOT_VISIBLE)
        assertTrue(hidden.enterViewLost)
        assertTrue(hidden.pauseSource)
        assertEquals("Camera off: app not visible", hidden.statusMessage)
        assertEquals("Camera off: app not visible", hidden.historyPausedNote)
        assertTrue(hidden.speakOnce)
        assertFalse(hidden.recalibrateOnReturn)
    }

    @Test
    fun `ThermalGovernor doubles on MODERATE pauses on SEVERE plus and restores on NONE or LIGHT`() {
        val base = Config.SAMPLE_MS_CARE

        val none = ThermalGovernor.evaluate(ThermalLevel.NONE, base)
        assertEquals(ThermalActionKind.NORMAL_INTERVAL, none.action)
        assertEquals(base, none.sampleIntervalMs)
        assertNull(none.pauseMs)

        val light = ThermalGovernor.evaluate(ThermalLevel.LIGHT, base)
        assertEquals(ThermalActionKind.NORMAL_INTERVAL, light.action)
        assertEquals(base, light.sampleIntervalMs)

        val moderate = ThermalGovernor.evaluate(ThermalLevel.MODERATE, base)
        assertEquals(ThermalActionKind.DOUBLE_INTERVAL, moderate.action)
        assertEquals(base * 2L, moderate.sampleIntervalMs)
        assertNull(moderate.pauseMs)

        for (hot in listOf(
            ThermalLevel.SEVERE,
            ThermalLevel.CRITICAL,
            ThermalLevel.EMERGENCY,
            ThermalLevel.SHUTDOWN
        )) {
            val hotDecision = ThermalGovernor.evaluate(hot, base)
            assertEquals(ThermalActionKind.PAUSE_INFERENCE, hotDecision.action)
            assertEquals(Config.THERMAL_SEVERE_PAUSE_MS, hotDecision.pauseMs)
            assertEquals("Paused: phone hot", hotDecision.statusMessage)
        }
    }

    @Test
    fun `CareEngine onSourceFailure enters VIEW_LOST with reason and never resets turning clock`() {
        val clock = FakeClock(start = 10_000L)
        val plan = CarePlan("Amma", intervalMin = 120, graceMin = 15, demoMode = false)
        val engine = CareEngine(clock = clock, plan = plan)
        engine.start(Posture.SUPINE)

        val originalLastConfirmed = engine.state.value.lastConfirmedAt
        val originalDueAt = engine.state.value.dueAt

        clock.advance(30_000L)
        engine.onSourceFailure("Camera busy")

        assertEquals(CareStateType.VIEW_LOST, engine.state.value.type)
        assertEquals("Camera busy", engine.state.value.viewLostReason)
        assertEquals(originalLastConfirmed, engine.state.value.lastConfirmedAt)
        assertEquals(originalDueAt, engine.state.value.dueAt)
    }

    @Test
    fun `CareEngine pause with app not visible preserves clock and resumes into CALIBRATING`() {
        val clock = FakeClock(start = 1_000L)
        val plan = CarePlan("Amma", intervalMin = 120, graceMin = 15, demoMode = false)
        val engine = CareEngine(clock = clock, plan = plan)
        engine.start(Posture.LEFT_SIDE)
        val originalDueAt = engine.state.value.dueAt

        clock.advance(5_000L)
        engine.pause("Paused: app not visible")
        assertEquals(CareStateType.PAUSED, engine.state.value.type)

        clock.advance(20_000L)
        engine.resume()
        assertEquals(CareStateType.CALIBRATING, engine.state.value.type)
        assertEquals(originalDueAt, engine.state.value.dueAt)
    }
}
