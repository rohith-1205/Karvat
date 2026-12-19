package karvat.app.care

import karvat.app.pose.PostureSource
import karvat.core.care.CareConfig
import karvat.core.care.CareEvent
import karvat.core.care.CareStateType
import karvat.core.care.Evidence
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import karvat.core.time.FakeClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MonitorSessionTest {

    private val demoPlan = CarePlan(
        patientAlias = "Bed-Demo",
        intervalMin = 120,
        graceMin = 0,
        demoMode = true
    )

    @Test
    fun `fake source SUPINE to LEFT_SIDE for hold time triggers CHANGE_DETECTED and confirm resets clock`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val source = ControlledFakeSource()
        val session = MonitorSession(
            clock = clock,
            plan = demoPlan,
            source = source,
            scope = this,
            observationDispatcher = Dispatchers.Unconfined,
            autoTick = false
        )

        session.startSession()
        assertEquals(1, source.startCount)

        // First valid observation starts monitoring in SUPINE at t = 1s.
        clock.advance(1_000L)
        source.emit(obs(Posture.SUPINE, clock.now()))
        assertEquals(CareStateType.MONITORING, session.state.value.type)
        assertEquals(Posture.SUPINE, session.state.value.currentPosture)
        assertEquals(1_000L, session.state.value.lastConfirmedAt)
        assertEquals(31_000L, session.state.value.dueAt)

        // Feed LEFT_SIDE every 1s for 15s (quorum at 4s, hold >= 10s by 14s).
        repeat(15) {
            clock.advance(1_000L)
            source.emit(obs(Posture.LEFT_SIDE, clock.now()))
        }

        assertEquals(CareStateType.CHANGE_DETECTED, session.state.value.type)
        assertEquals(Posture.LEFT_SIDE, session.state.value.detectedPosture)
        assertEquals(1_000L, session.state.value.lastConfirmedAt)

        val confirmTime = clock.now()
        session.confirm()

        assertEquals(CareStateType.MONITORING, session.state.value.type)
        assertEquals(Posture.LEFT_SIDE, session.state.value.currentPosture)
        assertEquals(confirmTime, session.state.value.lastConfirmedAt)
        assertEquals(confirmTime + 30_000L, session.state.value.dueAt)

        val lastTurn = session.events.value.filterIsInstance<CareEvent.TurnRecorded>().last()
        assertEquals(Evidence.VERIFIED, lastTurn.evidence)
        assertEquals(Posture.SUPINE, lastTurn.from)
        assertEquals(Posture.LEFT_SIDE, lastTurn.to)

        session.stopSession()
    }

    @Test
    fun `reject keeps clock unchanged while unclear triggers VIEW_LOST and pause stops source`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val source = ControlledFakeSource()
        val session = MonitorSession(
            clock = clock,
            plan = demoPlan,
            source = source,
            scope = this,
            observationDispatcher = Dispatchers.Unconfined,
            autoTick = false
        )

        session.startSession()
        source.emit(obs(Posture.SUPINE, clock.now()))
        assertEquals(0L, session.state.value.lastConfirmedAt)

        // Trigger CHANGE_DETECTED then reject -> clock does not reset.
        repeat(15) {
            clock.advance(1_000L)
            source.emit(obs(Posture.RIGHT_SIDE, clock.now()))
        }
        assertEquals(CareStateType.CHANGE_DETECTED, session.state.value.type)
        session.reject()
        assertEquals(CareStateType.MONITORING, session.state.value.type)
        assertEquals(Posture.SUPINE, session.state.value.currentPosture)
        assertEquals(0L, session.state.value.lastConfirmedAt)

        // Continuous UNCLEAR for > 20s (after 3 frames reach 60%) transitions to VIEW_LOST and keeps clock running.
        repeat(25) {
            clock.advance(1_000L)
            source.emit(obs(Posture.UNCLEAR, clock.now()))
            session.tick()
        }
        assertEquals(CareStateType.VIEW_LOST, session.state.value.type)
        assertEquals(0L, session.state.value.lastConfirmedAt)
        assertTrue(session.events.value.any { it is CareEvent.ViewLost })
        assertTrue(session.events.value.any { it is CareEvent.AlertFired && it.level == 1 })

        // Pause stops source; resume goes to CALIBRATING and restarts source.
        val stopsBefore = source.stopCount
        val startsBefore = source.startCount
        session.pause()
        assertEquals(CareStateType.PAUSED, session.state.value.type)
        assertEquals(stopsBefore + 1, source.stopCount)

        session.resume()
        assertEquals(CareStateType.CALIBRATING, session.state.value.type)
        assertEquals(startsBefore + 1, source.startCount)

        session.stopSession()
    }

    @Test
    fun `backgroundingKeepsClockAndAlertsRunning`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val source = ControlledFakeSource()
        val session = MonitorSession(
            clock = clock,
            plan = demoPlan,
            source = source,
            scope = this,
            observationDispatcher = Dispatchers.Unconfined,
            autoTick = false
        )

        session.startSession()
        source.emit(obs(Posture.SUPINE, clock.now()))
        val originalDueAt = session.state.value.dueAt
        val stopsBefore = source.stopCount

        session.pauseSourceForBackground("Camera off: app not visible")

        assertEquals(stopsBefore + 1, source.stopCount)
        assertEquals(CareStateType.VIEW_LOST, session.state.value.type)
        assertEquals("Camera off: app not visible", session.state.value.viewLostReason)
        assertEquals(originalDueAt, session.state.value.dueAt)

        // Turning clock keeps ticking and L1 alert still fires while backgrounded.
        clock.advance(CareConfig.DEMO_INTERVAL)
        session.tick()
        assertEquals(1, session.state.value.alertLevel)
        assertTrue(session.events.value.any { it is CareEvent.AlertFired && it.level == 1 })

        session.stopSession()
    }

    @Test
    fun `foregroundRestoresMonitoring`() = runBlocking {
        val clock = FakeClock(start = 0L)
        val source = ControlledFakeSource()
        val session = MonitorSession(
            clock = clock,
            plan = demoPlan,
            source = source,
            scope = this,
            observationDispatcher = Dispatchers.Unconfined,
            autoTick = false
        )

        session.startSession()
        source.emit(obs(Posture.SUPINE, clock.now()))
        session.pauseSourceForBackground("Camera off: app not visible")
        assertEquals(CareStateType.VIEW_LOST, session.state.value.type)

        val startsBefore = source.startCount
        session.resumeSourceFromBackground()
        assertEquals(startsBefore + 1, source.startCount)

        // Feeding stable SUPINE frames brings VIEW_LOST back to MONITORING via VIEW_RESTORED
        // (quorum at 4s + demo hold 10s = restored by 14s).
        repeat(15) {
            clock.advance(1_000L)
            source.emit(obs(Posture.SUPINE, clock.now()))
        }
        assertEquals(CareStateType.MONITORING, session.state.value.type)
        assertTrue(session.events.value.any { it is CareEvent.ViewRestored })

        session.stopSession()
    }

    private class ControlledFakeSource : PostureSource {
        private val _observations = MutableSharedFlow<PostureObservation>(
            replay = 0,
            extraBufferCapacity = 16,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        override val observations: Flow<PostureObservation> = _observations.asSharedFlow()

        var startCount = 0
            private set
        var stopCount = 0
            private set

        override fun start() {
            startCount++
        }

        override fun stop() {
            stopCount++
        }

        fun emit(observation: PostureObservation) {
            _observations.tryEmit(observation)
        }
    }

    private fun obs(posture: Posture, timeMs: Long): PostureObservation = PostureObservation(
        timeMs = timeMs,
        posture = posture,
        confidence = if (posture.isValid) 0.9f else 0.3f,
        quality = if (posture.isValid) Quality.OK else Quality.LOW_VISIBILITY,
        inferenceMs = 0,
        backend = "FAKE"
    )
}
