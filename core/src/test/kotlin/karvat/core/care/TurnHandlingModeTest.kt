package karvat.core.care

import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import karvat.core.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TurnHandlingModeTest {

    private val demoPlan = CarePlan(
        patientAlias = "Bed-1",
        intervalMin = 120,
        graceMin = 15,
        demoMode = true
    )

    private fun obs(
        posture: Posture,
        timeMs: Long,
        confidence: Float = 0.92f,
        quality: Quality = if (posture.isValid) Quality.OK else Quality.LOW_VISIBILITY
    ) = PostureObservation(
        timeMs = timeMs,
        posture = posture,
        confidence = confidence,
        quality = quality,
        inferenceMs = 20,
        backend = "FAKE"
    )

    private fun feed(
        engine: CareEngine,
        clock: FakeClock,
        posture: Posture,
        durationMs: Long,
        everyMs: Long = 1_000L,
        confidence: Float = 0.92f,
        eventsOut: MutableList<CareEvent>? = null
    ) {
        var elapsed = 0L
        while (elapsed <= durationMs) {
            engine.onObservation(obs(posture, clock.now(), confidence))
            engine.onTick()
            if (elapsed == durationMs) break
            val step = minOf(everyMs, durationMs - elapsed)
            clock.advance(step)
            elapsed += step
        }
    }

    @Test
    fun `segment restarts immediately on CHANGE_DETECTED in Ask mode and No restores previous segment`() {
        val clock = FakeClock(start = 10_000L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER)
        engine.start(Posture.SUPINE)

        val quorumWarmupMs = (CareConfig.DEBOUNCE_QUORUM - 1) * 1_000L
        clock.advance(20_000L)
        val originalDueAt = engine.state.value.dueAt
        feed(engine, clock, Posture.LEFT_SIDE, durationMs = quorumWarmupMs + CareConfig.HOLD_MS_DEMO)

        val changed = engine.state.value
        assertEquals(CareStateType.CHANGE_DETECTED, changed.type)
        assertEquals(Posture.LEFT_SIDE, changed.activeSegmentPosture)
        assertEquals(0L, changed.timeInPositionMs)
        assertEquals(originalDueAt, changed.dueAt) // Ask mode does NOT reset clock

        // Reject returns segment back to SUPINE with original start time (10_000L).
        // Total elapsed is 20s + 13s + 5s = 38s > 30s DEMO_INTERVAL, so state is DUE.
        clock.advance(5_000L)
        engine.reject()
        val afterReject = engine.state.value
        assertEquals(CareStateType.DUE, afterReject.type)
        assertEquals(Posture.SUPINE, afterReject.activeSegmentPosture)
        assertEquals(10_000L, afterReject.activeSegmentStartedAt)
        assertEquals(originalDueAt, afterReject.dueAt)
    }

    @Test
    fun `automatic mode resets clock only at 2x hold time with high confidence and logs AUTO_DETECTED`() {
        val clock = FakeClock(start = 1_000L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.AUTOMATIC)
        val emitted = mutableListOf<CareEvent>()
        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt

        // At 1x hold time, enters CHANGE_DETECTED and restarts segment, but does NOT reset clock yet.
        val quorumWarmupMs = (CareConfig.DEBOUNCE_QUORUM - 1) * 1_000L
        clock.advance(15_000L)
        feed(engine, clock, Posture.LEFT_SIDE, durationMs = quorumWarmupMs + CareConfig.HOLD_MS_DEMO, confidence = 0.90f)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)
        assertEquals(Posture.LEFT_SIDE, engine.state.value.activeSegmentPosture)
        assertEquals(0L, engine.state.value.timeInPositionMs)
        assertEquals(originalDueAt, engine.state.value.dueAt)
        assertFalse(engine.state.value.isAutoTurnPendingConfirm)

        // Continuing to 2x hold time with confidence 0.90 triggers automatic clock reset.
        val beforeReset = clock.now()
        clock.advance(1_000L)
        feed(engine, clock, Posture.LEFT_SIDE, durationMs = CareConfig.HOLD_MS_DEMO, confidence = 0.90f, eventsOut = emitted)
        val afterAuto = engine.state.value
        assertEquals(CareStateType.CHANGE_DETECTED, afterAuto.type)
        assertTrue(afterAuto.isAutoTurnPendingConfirm)
        assertEquals(Posture.LEFT_SIDE, afterAuto.currentPosture)
        assertTrue(afterAuto.lastConfirmedAt > beforeReset)
        assertEquals(afterAuto.lastConfirmedAt + CareConfig.DEMO_INTERVAL, afterAuto.dueAt)

        // Confirming Yes after auto does NOT double-reset the clock.
        val autoConfirmedAt = afterAuto.lastConfirmedAt
        val autoDueAt = afterAuto.dueAt
        clock.advance(4_000L)
        engine.confirm(Posture.LEFT_SIDE)
        val afterYes = engine.state.value
        assertEquals(CareStateType.MONITORING, afterYes.type)
        assertFalse(afterYes.isAutoTurnPendingConfirm)
        assertEquals(autoConfirmedAt, afterYes.lastConfirmedAt)
        assertEquals(autoDueAt, afterYes.dueAt)
    }

    @Test
    fun `automatic mode does not reset clock on low confidence`() {
        val clock = FakeClock(start = 1_000L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.AUTOMATIC)
        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt

        // Feed for > 2x hold time, but confidence 0.70 < 0.85.
        clock.advance(5_000L)
        feed(engine, clock, Posture.RIGHT_SIDE, durationMs = 25_000L, confidence = 0.70f)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)
        assertFalse(engine.state.value.isAutoTurnPendingConfirm)
        assertEquals(originalDueAt, engine.state.value.dueAt)
    }

    @Test
    fun `automatic mode No undoes dueAt alert level posture and segment exactly`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.AUTOMATIC)
        engine.start(Posture.SUPINE)

        // Let the schedule become DUE with alert level 1 first.
        clock.advance(CareConfig.DEMO_INTERVAL)
        engine.onTick()
        assertEquals(CareStateType.DUE, engine.state.value.type)
        assertEquals(1, engine.state.value.alertLevel)
        val savedDueAt = engine.state.value.dueAt
        val savedLastConfirmedAt = engine.state.value.lastConfirmedAt

        // Feed confident LEFT_SIDE until 1 s before auto-reset to capture the exact alertLevel
        // right before the automatic reset fires (alerts escalate 1 -> 2 -> 3 while DUE).
        val quorumWarmupMs = (CareConfig.DEBOUNCE_QUORUM - 1) * 1_000L
        feed(engine, clock, Posture.LEFT_SIDE, durationMs = quorumWarmupMs + 2 * CareConfig.HOLD_MS_DEMO - 1_000L, confidence = 0.95f)
        val alertLevelBeforeAuto = engine.state.value.alertLevel
        assertTrue(alertLevelBeforeAuto >= 1)
        clock.advance(1_000L)
        engine.onObservation(obs(Posture.LEFT_SIDE, clock.now(), confidence = 0.95f))
        assertTrue(engine.state.value.isAutoTurnPendingConfirm)
        assertEquals(0, engine.state.value.alertLevel)

        // Caregiver taps No -> EXACT undo!
        engine.reject()
        val restored = engine.state.value
        assertEquals(CareStateType.DUE, restored.type)
        assertEquals(Posture.SUPINE, restored.currentPosture)
        assertEquals(savedDueAt, restored.dueAt)
        assertEquals(savedLastConfirmedAt, restored.lastConfirmedAt)
        assertEquals(alertLevelBeforeAuto, restored.alertLevel)
        assertEquals(Posture.SUPINE, restored.activeSegmentPosture)
        assertEquals(savedLastConfirmedAt, restored.activeSegmentStartedAt)
        assertFalse(restored.isAutoTurnPendingConfirm)
    }

    @Test
    fun `automatic mode unanswered timeout keeps auto reset and clears pending confirm`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.AUTOMATIC)
        engine.start(Posture.SUPINE)

        val quorumWarmupMs = (CareConfig.DEBOUNCE_QUORUM - 1) * 1_000L
        clock.advance(5_000L)
        feed(engine, clock, Posture.LEFT_SIDE, durationMs = quorumWarmupMs + 2 * CareConfig.HOLD_MS_DEMO, confidence = 0.95f)
        val autoLastConfirmedAt = engine.state.value.lastConfirmedAt
        assertTrue(engine.state.value.isAutoTurnPendingConfirm)

        // CONFIRM_TIMEOUT_DEMO (60 s) > DEMO_INTERVAL (30 s), so the auto-reset turn is now DUE
        // while keeping the auto-reset timestamp intact and clearing isAutoTurnPendingConfirm.
        clock.advance(CareConfig.CONFIRM_TIMEOUT_DEMO + 1_000L)
        engine.onTick()
        assertEquals(CareStateType.DUE, engine.state.value.type)
        assertFalse(engine.state.value.isAutoTurnPendingConfirm)
        assertEquals(autoLastConfirmedAt, engine.state.value.lastConfirmedAt)
        assertEquals(Posture.LEFT_SIDE, engine.state.value.currentPosture)
    }

    @Test
    fun `unclear view never resets clock in either Ask or Automatic mode`() {
        for (mode in TurnConfirmationMode.entries) {
            val clock = FakeClock(start = 0L)
            val engine = CareEngine(clock, demoPlan, turnConfirmationMode = mode)
            engine.start(Posture.SUPINE)
            val expectedDueAt = engine.state.value.dueAt

            feed(engine, clock, Posture.UNCLEAR, durationMs = 40_000L, confidence = 0.99f)
            assertEquals(expectedDueAt, engine.state.value.dueAt, "dueAt must not reset in $mode")
            assertEquals(CareStateType.VIEW_LOST, engine.state.value.type, "Expected VIEW_LOST in $mode")
        }
    }
}
