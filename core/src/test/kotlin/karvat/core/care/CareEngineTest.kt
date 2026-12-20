package karvat.core.care

import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import karvat.core.time.FakeClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CareEngineTest {

    private val carePlan = CarePlan(
        patientAlias = "Bed-1",
        intervalMin = 120,
        graceMin = 15,
        demoMode = false
    )

    private val demoPlan = CarePlan(
        patientAlias = "Demo-1",
        intervalMin = 120,
        graceMin = 0,
        demoMode = true
    )

    @Test
    fun `T1 dueTimeIsLastConfirmedPlusInterval`() {
        val careClock = FakeClock(start = 1_000L)
        val careEngine = CareEngine(careClock, carePlan)
        careEngine.start(Posture.SUPINE)

        assertEquals(1_000L, careEngine.state.value.lastConfirmedAt)
        assertEquals(1_000L + 120 * CareConfig.MS_PER_MINUTE, careEngine.state.value.dueAt)

        val demoClock = FakeClock(start = 5_000L)
        val demoEngine = CareEngine(demoClock, demoPlan)
        demoEngine.start(Posture.SUPINE)

        assertEquals(5_000L, demoEngine.state.value.lastConfirmedAt)
        assertEquals(5_000L + CareConfig.DEMO_INTERVAL, demoEngine.state.value.dueAt)
    }

    @Test
    fun `T2 reachingDueTimeFiresLevel1Alert`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        clock.advance(CareConfig.DEMO_INTERVAL - 1L)
        engine.onTick()
        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(0, engine.state.value.alertLevel)
        assertTrue(events.isEmpty())

        clock.advance(1L)
        engine.onTick()
        assertEquals(CareStateType.DUE, engine.state.value.type)
        assertEquals(1, engine.state.value.alertLevel)
        assertEquals(listOf(CareEvent.AlertFired(level = 1, at = CareConfig.DEMO_INTERVAL)), events)

        job.cancel()
    }

    @Test
    fun `T3 alertLadderFiresInOrder`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)

        // L1 at dueAt (30s), L2 at +10s (40s), L3 at +20s (50s), L3 repeats every 10s (60s, 70s).
        clock.advance(30_000L)
        engine.onTick()
        clock.advance(10_000L)
        engine.onTick()
        clock.advance(10_000L)
        engine.onTick()
        clock.advance(10_000L)
        engine.onTick()
        clock.advance(10_000L)
        engine.onTick()

        val alertLevels = events.filterIsInstance<CareEvent.AlertFired>().map { it.level }
        assertEquals(listOf(1, 2, 3, 3, 3), alertLevels)

        job.cancel()
    }

    @Test
    fun `T4 singleOddFrameDoesNotTriggerChange`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        engine.feed(clock, Posture.SUPINE, seconds = 5, everyMs = 1_000L)
        clock.advance(1_000L)
        engine.onObservation(obs(Posture.LEFT_SIDE, clock.now()))
        engine.feed(clock, Posture.SUPINE, seconds = 12, everyMs = 1_000L)

        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(Posture.SUPINE, engine.state.value.currentPosture)
        assertTrue(events.none { it is CareEvent.ChangeDetected })

        job.cancel()
    }

    @Test
    fun `T5 newPostureShorterThanHoldDoesNotTriggerChange`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        // 5 seconds is shorter than quorum (2 s at 1 s cadence) + TURN_HOLD_MS_DEMO (4 s).
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 5, everyMs = 1_000L)
        engine.feed(clock, Posture.SUPINE, seconds = 5, everyMs = 1_000L)

        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertTrue(events.none { it is CareEvent.ChangeDetected })

        job.cancel()
    }

    @Test
    fun `T6 stableNewPostureTriggersChangeDetected`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 15, everyMs = 1_000L)

        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)
        assertEquals(Posture.LEFT_SIDE, engine.state.value.detectedPosture)
        assertEquals(Posture.SUPINE, engine.state.value.currentPosture)
        assertEquals(0L, engine.state.value.lastConfirmedAt)
        assertTrue(events.any { it is CareEvent.ChangeDetected && it.to == Posture.LEFT_SIDE })

        job.cancel()
    }

    @Test
    fun `T7 confirmResetsClockAndStopsAlerts`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        // Trigger DUE alert (t=30s) and then stable new posture.
        clock.advance(CareConfig.DEMO_INTERVAL)
        engine.onTick()
        assertEquals(1, engine.state.value.alertLevel)

        engine.feed(clock, Posture.LEFT_SIDE, seconds = 15, everyMs = 1_000L)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)

        val confirmAt = clock.now()
        engine.confirm()

        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(Posture.LEFT_SIDE, engine.state.value.currentPosture)
        assertNull(engine.state.value.detectedPosture)
        assertEquals(confirmAt, engine.state.value.lastConfirmedAt)
        assertEquals(confirmAt + CareConfig.DEMO_INTERVAL, engine.state.value.dueAt)
        assertEquals(0, engine.state.value.alertLevel)

        val turn = events.filterIsInstance<CareEvent.TurnRecorded>().last()
        assertEquals(Evidence.VERIFIED, turn.evidence)
        assertEquals(Posture.SUPINE, turn.from)
        assertEquals(Posture.LEFT_SIDE, turn.to)

        // Advancing slightly should not emit any more alerts because the clock reset.
        val alertCountBefore = events.count { it is CareEvent.AlertFired }
        clock.advance(5_000L)
        engine.onTick()
        assertEquals(alertCountBefore, events.count { it is CareEvent.AlertFired })

        job.cancel()
    }

    @Test
    fun `T8 rejectDoesNotResetClock`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 15, everyMs = 1_000L)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)

        engine.reject()

        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(Posture.SUPINE, engine.state.value.currentPosture)
        assertNull(engine.state.value.detectedPosture)
        assertEquals(0L, engine.state.value.lastConfirmedAt)
        assertEquals(originalDueAt, engine.state.value.dueAt)

        val turn = events.filterIsInstance<CareEvent.TurnRecorded>().last()
        assertEquals(Evidence.REJECTED, turn.evidence)

        job.cancel()
    }

    @Test
    fun `T9 unansweredChangeTimesOutWithoutReset`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, carePlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt
        engine.feed(clock, Posture.RIGHT_SIDE, seconds = 85, everyMs = 5_000L)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)

        clock.advance(CareConfig.CONFIRM_TIMEOUT)
        engine.onTick()

        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(Posture.SUPINE, engine.state.value.currentPosture)
        assertNull(engine.state.value.detectedPosture)
        assertEquals(0L, engine.state.value.lastConfirmedAt)
        assertEquals(originalDueAt, engine.state.value.dueAt)

        val turn = events.filterIsInstance<CareEvent.TurnRecorded>().last()
        assertEquals(Evidence.DETECTED_UNCONFIRMED, turn.evidence)

        job.cancel()
    }

    @Test
    fun `T10 unclearViewNeverResetsTheClock`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val shortCarePlan = CarePlan(patientAlias = "Bed-2", intervalMin = 30, graceMin = 5, demoMode = false)
        val engine = CareEngine(clock, shortCarePlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt

        // Feed 1 simulated hour of continuous UNCLEAR frames, ticking every step.
        engine.feed(clock, Posture.UNCLEAR, seconds = 3600, everyMs = 5_000L, tickEachStep = true)

        assertEquals(0L, engine.state.value.lastConfirmedAt)
        assertEquals(originalDueAt, engine.state.value.dueAt)
        assertEquals(CareStateType.VIEW_LOST, engine.state.value.type)
        assertTrue(events.any { it is CareEvent.ViewLost })
        assertTrue(events.any { it is CareEvent.AlertFired && it.at >= originalDueAt })
        assertEquals(1, events.count { it is CareEvent.TurnRecorded && it.evidence == Evidence.MISSED })
        assertTrue(events.none { it is CareEvent.TurnRecorded && it.evidence == Evidence.VERIFIED })

        job.cancel()
    }

    @Test
    fun `T11 manualTurnDuringViewLostResetsClock`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        engine.feed(clock, Posture.UNCLEAR, seconds = 25, everyMs = 1_000L)
        assertEquals(CareStateType.VIEW_LOST, engine.state.value.type)

        val turnAt = clock.now()
        engine.manualTurn(Posture.RIGHT_SIDE)

        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(Posture.RIGHT_SIDE, engine.state.value.currentPosture)
        assertEquals(turnAt, engine.state.value.lastConfirmedAt)
        assertEquals(turnAt + CareConfig.DEMO_INTERVAL, engine.state.value.dueAt)
        assertEquals(0, engine.state.value.alertLevel)

        val turn = events.filterIsInstance<CareEvent.TurnRecorded>().last()
        assertEquals(Evidence.CAREGIVER_ONLY, turn.evidence)
        assertEquals(Posture.SUPINE, turn.from)
        assertEquals(Posture.RIGHT_SIDE, turn.to)

        job.cancel()
    }

    @Test
    fun `T12 pauseIgnoresObservationsAndResumeGoesToCalibrating`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        engine.pause()
        assertEquals(CareStateType.PAUSED, engine.state.value.type)

        engine.feed(clock, Posture.LEFT_SIDE, seconds = 20, everyMs = 1_000L)
        assertEquals(CareStateType.PAUSED, engine.state.value.type)
        assertEquals(Posture.SUPINE, engine.state.value.currentPosture)
        assertTrue(events.none { it is CareEvent.ChangeDetected })

        engine.resume()
        assertEquals(CareStateType.CALIBRATING, engine.state.value.type)
        assertTrue(events.any { it is CareEvent.Paused })
        assertTrue(events.any { it is CareEvent.Resumed })

        job.cancel()
    }

    @Test
    fun `T13 snoozeIsLoggedAndDelaysNextAlert`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        // Before DUE, snooze is ignored.
        clock.advance(25_000L)
        assertTrue(!engine.snooze(minutes = 1))

        // Become DUE with L1 at t = 30s, then snooze 10s (demo short).
        clock.advance(5_000L)
        engine.onTick()
        assertEquals(CareStateType.DUE, engine.state.value.type)
        assertEquals(1, engine.state.value.alertLevel)
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))

        assertTrue(events.any { it is CareEvent.Snoozed && it.at == 30_000L && it.untilMs == 40_000L })
        assertEquals(40_000L, engine.state.value.snoozedUntil)

        // Inside snooze window (t = 35s) -> no alert fires.
        clock.advance(5_000L)
        engine.onTick()
        assertEquals(1, events.count { it is CareEvent.AlertFired })

        // Once snooze expires at 40s, re-alerts at the SAME level (L1).
        clock.advance(5_000L)
        engine.onTick()
        assertEquals(1, engine.state.value.alertLevel)
        assertTrue(events.any { it == CareEvent.AlertFired(level = 1, at = 40_000L) })

        job.cancel()
    }

    @Test
    fun `T14 engineCanBeRestoredFromSavedState`() {
        val clock = FakeClock(start = 500_000L)
        val savedLastConfirmedAt = 100_000L
        val restored = CareEngine(
            clock = clock,
            plan = carePlan,
            savedLastConfirmedAt = savedLastConfirmedAt,
            savedPosture = Posture.RIGHT_SIDE
        )

        assertEquals(CareStateType.MONITORING, restored.state.value.type)
        assertEquals(Posture.RIGHT_SIDE, restored.state.value.currentPosture)
        assertEquals(savedLastConfirmedAt, restored.state.value.lastConfirmedAt)
        assertEquals(savedLastConfirmedAt + 120 * CareConfig.MS_PER_MINUTE, restored.state.value.dueAt)
        assertEquals(400_000L, restored.state.value.timeInPositionMs)
    }

    @Test
    fun `T15 lateConfirmIsNotOnTime`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, carePlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        // dueAt = 120 min, grace = 15 min -> deadline = 135 min.
        clock.advance(135 * CareConfig.MS_PER_MINUTE)
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 85, everyMs = 5_000L)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)

        engine.confirm()
        val turn = events.filterIsInstance<CareEvent.TurnRecorded>().last()
        assertEquals(Evidence.VERIFIED, turn.evidence)
        assertFalse(turn.onTime)

        job.cancel()
    }

    @Test
    fun `alertsStillFireWhileCalibrating`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        engine.pause()
        engine.resume()
        assertEquals(CareStateType.CALIBRATING, engine.state.value.type)

        clock.advance(CareConfig.DEMO_INTERVAL)
        engine.onTick()
        assertEquals(1, engine.state.value.alertLevel)
        assertTrue(events.any { it is CareEvent.AlertFired && it.level == 1 })

        clock.advance(CareConfig.ALERT_L2_AFTER_DEMO)
        engine.onTick()
        assertEquals(2, engine.state.value.alertLevel)
        assertTrue(events.any { it is CareEvent.AlertFired && it.level == 2 })

        job.cancel()
    }

    @Test
    fun `unclearDuringCalibratingLeadsToViewLost`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        val originalDueAt = engine.state.value.dueAt
        engine.pause()
        engine.resume()
        assertEquals(CareStateType.CALIBRATING, engine.state.value.type)

        engine.feed(clock, Posture.UNCLEAR, seconds = 25, everyMs = 1_000L, tickEachStep = true)
        assertEquals(CareStateType.VIEW_LOST, engine.state.value.type)
        assertEquals(originalDueAt, engine.state.value.dueAt)
        assertTrue(events.any { it is CareEvent.ViewLost })

        job.cancel()
    }

    @Test
    fun `rejectedPostureIsNotPromptedAgainImmediately`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        val events = mutableListOf<CareEvent>()
        val job = collectEvents(engine, events)

        engine.start(Posture.SUPINE)
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 15, everyMs = 1_000L)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)

        engine.reject()
        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        val promptCountAfterReject = events.count { it is CareEvent.ChangeDetected }

        // Immediately seeing the same LEFT_SIDE posture again must NOT nag.
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 15, everyMs = 1_000L)
        assertEquals(CareStateType.MONITORING, engine.state.value.type)
        assertEquals(promptCountAfterReject, events.count { it is CareEvent.ChangeDetected })

        // After the 30 s demo cooldown passes, LEFT_SIDE may prompt again.
        clock.advance(CareConfig.SUPPRESS_SAME_POSTURE_DEMO_MS)
        engine.feed(clock, Posture.LEFT_SIDE, seconds = 15, everyMs = 1_000L)
        assertEquals(CareStateType.CHANGE_DETECTED, engine.state.value.type)
        assertEquals(promptCountAfterReject + 1, events.count { it is CareEvent.ChangeDetected })

        job.cancel()
    }

    @Test
    fun `demoModeUsesSixtySecondGraceWhileCareModeUsesPlanGrace`() = runBlocking {
        val demoClock = FakeClock(start = 0L)
        val demoEngine = CareEngine(demoClock, demoPlan)
        val demoEvents = mutableListOf<CareEvent>()
        val demoJob = collectEvents(demoEngine, demoEvents)

        demoEngine.start(Posture.SUPINE)
        // dueAt = 30s; GRACE_DEMO_MS = 60s -> MISSED only after 90s.
        demoClock.advance(CareConfig.DEMO_INTERVAL + CareConfig.GRACE_DEMO_MS)
        demoEngine.onTick()
        assertTrue(demoEvents.none { it is CareEvent.TurnRecorded && it.evidence == Evidence.MISSED })

        demoClock.advance(1L)
        demoEngine.onTick()
        assertEquals(1, demoEvents.count { it is CareEvent.TurnRecorded && it.evidence == Evidence.MISSED })
        demoJob.cancel()

        val careClock = FakeClock(start = 0L)
        val careEngine = CareEngine(careClock, carePlan)
        val careEvents = mutableListOf<CareEvent>()
        val careJob = collectEvents(careEngine, careEvents)

        careEngine.start(Posture.SUPINE)
        careClock.advance((carePlan.intervalMin + carePlan.graceMin) * CareConfig.MS_PER_MINUTE + 1L)
        careEngine.onTick()
        assertEquals(1, careEvents.count { it is CareEvent.TurnRecorded && it.evidence == Evidence.MISSED })
        careJob.cancel()
    }

    private fun kotlinx.coroutines.CoroutineScope.collectEvents(
        engine: CareEngine,
        sink: MutableList<CareEvent>
    ): Job = launch(context = Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
        engine.events.collect { event -> sink.add(event) }
    }

    private fun CareEngine.feed(
        clock: FakeClock,
        posture: Posture,
        seconds: Int,
        everyMs: Long,
        tickEachStep: Boolean = false
    ) {
        val totalMs = seconds * 1_000L
        var elapsed = 0L
        while (elapsed < totalMs) {
            val step = minOf(everyMs, totalMs - elapsed)
            clock.advance(step)
            elapsed += step
            onObservation(obs(posture, clock.now()))
            if (tickEachStep) {
                onTick()
            }
        }
    }

    private fun obs(posture: Posture, timeMs: Long): PostureObservation = PostureObservation(
        timeMs = timeMs,
        posture = posture,
        confidence = if (posture.isValid) 0.92f else 0.30f,
        quality = if (posture.isValid) Quality.OK else Quality.LOW_VISIBILITY,
        inferenceMs = 15,
        backend = "CPU"
    )
}
