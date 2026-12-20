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

class FastTurnTimingTest {

    private val demoPlan = CarePlan(patientAlias = "Bed-Demo", intervalMin = 120, graceMin = 15, demoMode = true)
    private val carePlan = CarePlan(patientAlias = "Bed-Care", intervalMin = 120, graceMin = 15, demoMode = false)

    private fun obs(
        posture: Posture,
        timeMs: Long,
        confidence: Float = 0.92f
    ) = PostureObservation(
        timeMs = timeMs,
        posture = posture,
        confidence = confidence,
        quality = if (posture.isValid) Quality.OK else Quality.LOW_VISIBILITY,
        inferenceMs = 20,
        backend = "FAKE"
    )

    @Test
    fun `demo mode detects TURN_SEEN fast and counts TURN_COUNTED within 8 s while MONITORING`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER)
        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt

        val turnStartMs = 5_000L
        clock.advance(turnStartMs)
        var seenLatencyMs: Long? = null
        var countedLatencyMs: Long? = null

        for (step in 0 until 16) {
            engine.onObservation(obs(Posture.LEFT_SIDE, clock.now(), confidence = 0.90f))
            engine.onTick()
            if (seenLatencyMs == null && engine.state.value.turnStage == TurnStage.TURN_SEEN) {
                seenLatencyMs = clock.now() - turnStartMs
            }
            if (countedLatencyMs == null && engine.state.value.type == CareStateType.CHANGE_DETECTED) {
                countedLatencyMs = clock.now() - turnStartMs
                break
            }
            clock.advance(500L)
        }

        assertTrue(seenLatencyMs != null && seenLatencyMs <= 2_000L, "Expected TURN_SEEN <= 2s, got $seenLatencyMs")
        assertTrue(countedLatencyMs != null && countedLatencyMs <= 8_000L, "Expected TURN_COUNTED <= 8s, got $countedLatencyMs")
        assertEquals(TurnStage.TURN_COUNTED, engine.state.value.turnStage)
        assertEquals(originalDueAt, engine.state.value.dueAt) // Ask mode does NOT reset clock
    }

    @Test
    fun `care mode with 500 ms burst cadence counts turn within 20 s`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, carePlan, turnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER)
        engine.start(Posture.SUPINE)

        val turnStartMs = 10_000L
        clock.advance(turnStartMs)
        var countedLatencyMs: Long? = null

        for (step in 0 until 45) {
            engine.onObservation(obs(Posture.RIGHT_SIDE, clock.now(), confidence = 0.90f))
            engine.onTick()
            if (engine.state.value.type == CareStateType.CHANGE_DETECTED) {
                countedLatencyMs = clock.now() - turnStartMs
                break
            }
            clock.advance(500L)
        }

        assertTrue(countedLatencyMs != null && countedLatencyMs <= 20_000L, "Expected care TURN_COUNTED <= 20s, got $countedLatencyMs")
    }

    @Test
    fun `brief roll shorter than hold cancels cleanly with no CHANGE_DETECTED and no clock change`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER)
        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt

        // 3 frames of LEFT_SIDE at 500 ms -> TURN_SEEN (only 1.0 s < 4 s hold).
        repeat(3) {
            engine.onObservation(obs(Posture.LEFT_SIDE, clock.now()))
            clock.advance(500L)
        }
        assertEquals(TurnStage.TURN_SEEN, engine.state.value.turnStage)

        // Return to SUPINE before hold expires -> TURN_CANCELLED.
        repeat(4) {
            engine.onObservation(obs(Posture.SUPINE, clock.now()))
            clock.advance(500L)
        }
        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(TurnStage.TURN_CANCELLED, engine.state.value.turnStage)
        assertEquals(originalDueAt, engine.state.value.dueAt)
    }

    @Test
    fun `flicker UNCLEAR frames during a turn do not trigger VIEW_LOST`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER)
        engine.start(Posture.SUPINE)

        // Reach TURN_SEEN.
        repeat(3) {
            engine.onObservation(obs(Posture.LEFT_SIDE, clock.now()))
            clock.advance(500L)
        }
        assertEquals(TurnStage.TURN_SEEN, engine.state.value.turnStage)

        // Brief burst of UNCLEAR frames (< UNCLEAR_LIMIT_DEMO) during turn.
        repeat(5) {
            engine.onObservation(obs(Posture.UNCLEAR, clock.now(), confidence = 0f))
            clock.advance(500L)
        }
        assertFalse(engine.state.value.type == CareStateType.VIEW_LOST)
    }

    @Test
    fun `automatic mode resets right at Stage 2 hold when confidence is high and No restores exactly`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan, turnConfirmationMode = TurnConfirmationMode.AUTOMATIC)
        engine.start(Posture.SUPINE)
        val savedDueAt = engine.state.value.dueAt
        val savedLastConfirmed = engine.state.value.lastConfirmedAt

        clock.advance(2_000L)
        for (step in 0 until 15) {
            engine.onObservation(obs(Posture.LEFT_SIDE, clock.now(), confidence = 0.92f))
            if (engine.state.value.type == CareStateType.CHANGE_DETECTED) break
            clock.advance(500L)
        }
        assertTrue(engine.state.value.isAutoTurnPendingConfirm)
        assertEquals(Posture.LEFT_SIDE, engine.state.value.currentPosture)

        engine.reject()
        assertEquals(savedDueAt, engine.state.value.dueAt)
        assertEquals(savedLastConfirmed, engine.state.value.lastConfirmedAt)
        assertEquals(Posture.SUPINE, engine.state.value.currentPosture)
        assertEquals(Posture.SUPINE, engine.state.value.activeSegmentPosture)
        assertFalse(engine.state.value.isAutoTurnPendingConfirm)
    }
}
