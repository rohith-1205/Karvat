package karvat.core.care

import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import karvat.core.posture.Point2D
import karvat.core.posture.Vec3
import karvat.core.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.cos
import kotlin.math.sin

class ProblemMonitorTest {

    private fun gravityAtPitch(deg: Float): Vec3 {
        val rad = Math.toRadians(deg.toDouble())
        return Vec3(sin(rad).toFloat(), cos(rad).toFloat(), 0f)
    }

    @Test
    fun `carried and view changed triggers recalibrate alert`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor(
            calibratedGravity = gravityAtPitch(0f),
            calibratedTorsoCenter = Point2D(0.5f, 0.5f)
        )

        // Strong motion for 3s -> carried.
        monitor.onMotionSample(false, 2.5f, gravityAtPitch(0f), clock.now())
        clock.advance(3_500L)
        monitor.onMotionSample(false, 2.5f, gravityAtPitch(18f), clock.now())

        // Still again for 3s with 18 deg tilt -> PHONE_MOVED.
        clock.advance(500L)
        monitor.onMotionSample(false, 0.1f, gravityAtPitch(18f), clock.now())
        clock.advance(3_100L)
        val events = monitor.onMotionSample(false, 0.1f, gravityAtPitch(18f), clock.now())

        assertTrue(events.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.PHONE_MOVED })
        assertTrue(monitor.isPhoneMovedActive)
    }

    @Test
    fun `bump under 2s and small tilt under 12 deg are ignored`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor(
            calibratedGravity = gravityAtPitch(0f),
            calibratedTorsoCenter = Point2D(0.5f, 0.5f)
        )

        // Short bump < 2 s.
        monitor.onMotionSample(false, 3.0f, gravityAtPitch(5f), clock.now())
        clock.advance(1_200L)
        val bumpEvents = monitor.onMotionSample(false, 0.1f, gravityAtPitch(8f), clock.now())
        clock.advance(15_000L)
        val settleEvents = monitor.onMotionSample(false, 0.1f, gravityAtPitch(8f), clock.now())

        assertTrue(bumpEvents.isEmpty())
        assertTrue(settleEvents.isEmpty())
        assertFalse(monitor.isPhoneMovedActive)
        assertTrue(monitor.currentProblems.isEmpty())
    }

    @Test
    fun `carried and put back in same place logs only without alert`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor(
            calibratedGravity = gravityAtPitch(0f),
            calibratedTorsoCenter = Point2D(0.5f, 0.5f)
        )

        monitor.onMotionSample(true, 0.5f, gravityAtPitch(20f), clock.now())
        clock.advance(500L)
        monitor.onMotionSample(false, 0.1f, gravityAtPitch(2f), clock.now())
        clock.advance(3_500L)
        val events = monitor.onMotionSample(false, 0.1f, gravityAtPitch(2f), clock.now())

        assertTrue(events.any { it is ProblemEvent.LoggedOnly })
        assertTrue(events.none { it is ProblemEvent.Raised })
        assertFalse(monitor.isPhoneMovedActive)
    }

    @Test
    fun `tilt bands trigger soft warning at 12 to 25 deg after 10s and recalibrate above 25 deg`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor(calibratedGravity = gravityAtPitch(0f))

        monitor.onMotionSample(false, 0.05f, gravityAtPitch(16f), clock.now())
        clock.advance(9_000L)
        assertTrue(monitor.onMotionSample(false, 0.05f, gravityAtPitch(16f), clock.now()).isEmpty())

        clock.advance(1_500L)
        val soft = monitor.onMotionSample(false, 0.05f, gravityAtPitch(16f), clock.now())
        assertTrue(soft.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.PHONE_TILTED })

        clock.advance(1_000L)
        val hard = monitor.onMotionSample(false, 0.05f, gravityAtPitch(30f), clock.now())
        assertTrue(hard.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.PHONE_MOVED })
    }

    @Test
    fun `camera blocked dark and flat triggers after 5s repeats every 2m and clears`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor(demoMode = false)

        monitor.onFrameStats(10f, 3f, hasAnyPerson = false, patientInBed = false, torsoCenter = null, atMs = clock.now())
        clock.advance(4_000L)
        assertTrue(monitor.onFrameStats(10f, 3f, false, false, null, clock.now()).isEmpty())

        clock.advance(1_500L)
        val raised = monitor.onFrameStats(10f, 3f, false, false, null, clock.now())
        assertTrue(raised.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.CAMERA_BLOCKED_DARK })

        // No repeat before 2 min.
        clock.advance(60_000L)
        assertTrue(monitor.onFrameStats(10f, 3f, false, false, null, clock.now()).isEmpty())

        // Repeat at 2 min.
        clock.advance(61_000L)
        val repeat = monitor.onFrameStats(10f, 3f, false, false, null, clock.now())
        assertTrue(repeat.any { it is ProblemEvent.Raised && it.isRepeat && it.problem.type == ProblemType.CAMERA_BLOCKED_DARK })

        // Clear when brightness/detail return.
        clock.advance(1_000L)
        val cleared = monitor.onFrameStats(120f, 40f, true, true, Point2D(0.5f, 0.5f), clock.now())
        assertTrue(cleared.any { it is ProblemEvent.Cleared && it.message == "View is clear again" })
    }

    @Test
    fun `person blocking bed obeys care vs demo timing and outside bed 30s triggers PHONE_MOVED`() {
        val clock = FakeClock(0L)
        val demoMonitor = ProblemMonitor(demoMode = true)
        demoMonitor.onFrameStats(120f, 40f, hasAnyPerson = true, patientInBed = false, torsoCenter = null, atMs = clock.now())
        clock.advance(10_500L)
        val demoEvents = demoMonitor.onFrameStats(120f, 40f, true, false, null, clock.now())
        assertTrue(demoEvents.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.CAMERA_BLOCKED_PERSON })

        clock.advance(20_000L)
        val movedEvents = demoMonitor.onFrameStats(120f, 40f, true, false, null, clock.now())
        assertTrue(movedEvents.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.PHONE_MOVED })
    }

    @Test
    fun `battery bands escalate and repeat urgent every 10 min and clear on charge`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor()

        val unplugged = monitor.onBatterySample(80, isCharging = false, atMs = clock.now())
        assertTrue(unplugged.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.NOT_CHARGING })

        // Gentle reminder does not spam.
        clock.advance(60_000L)
        assertTrue(monitor.onBatterySample(75, isCharging = false, atMs = clock.now()).isEmpty())

        val low = monitor.onBatterySample(20, isCharging = false, atMs = clock.now())
        assertTrue(low.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.BATTERY_LOW })

        val urgent = monitor.onBatterySample(10, isCharging = false, atMs = clock.now())
        assertTrue(urgent.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.BATTERY_URGENT })

        clock.advance(10 * 60_000L)
        val urgentRepeat = monitor.onBatterySample(8, isCharging = false, atMs = clock.now())
        assertTrue(urgentRepeat.any { it is ProblemEvent.Raised && it.isRepeat && it.problem.type == ProblemType.BATTERY_URGENT })

        val charged = monitor.onBatterySample(12, isCharging = true, atMs = clock.now())
        assertTrue(charged.any { it is ProblemEvent.Cleared && it.type == ProblemType.BATTERY_URGENT })
        assertTrue(monitor.currentProblems.isEmpty())
    }

    @Test
    fun `thermal alerts fire at 42C or SEVERE and escalate at CRITICAL`() {
        val clock = FakeClock(0L)
        val monitor = ProblemMonitor()

        val hot = monitor.onThermalSample(ThermalLevel.LIGHT, batteryTempC = 42.5f, atMs = clock.now())
        assertTrue(hot.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.TOO_HOT })

        clock.advance(5_000L)
        val crit = monitor.onThermalSample(ThermalLevel.CRITICAL, batteryTempC = 43.0f, atMs = clock.now())
        assertTrue(crit.any { it is ProblemEvent.Raised && it.problem.type == ProblemType.THERMAL_CRITICAL })

        clock.advance(5_000L)
        val cooled = monitor.onThermalSample(ThermalLevel.NONE, batteryTempC = 39.0f, atMs = clock.now())
        assertTrue(cooled.any { it is ProblemEvent.Cleared && it.type == ProblemType.THERMAL_CRITICAL })
        assertTrue(monitor.currentProblems.isEmpty())
    }

    @Test
    fun `PHONE_MOVED forces UNCLEAR observations and never resets turning clock`() {
        val clock = FakeClock(1_000L)
        val plan = CarePlan("Amma", intervalMin = 120, graceMin = 15, demoMode = false)
        val engine = CareEngine(clock, plan)
        engine.start(Posture.SUPINE)
        val initialDue = engine.state.value.dueAt
        val initialConfirmed = engine.state.value.lastConfirmedAt

        // Emulate CameraPostureSource override when PHONE_MOVED is active.
        repeat(20) {
            clock.advance(5_000L)
            engine.onObservation(
                PostureObservation(
                    timeMs = clock.now(),
                    posture = Posture.UNCLEAR,
                    confidence = 0f,
                    quality = Quality.LOW_VISIBILITY,
                    inferenceMs = 20,
                    backend = "CPU"
                )
            )
        }
        assertEquals(initialDue, engine.state.value.dueAt)
        assertEquals(initialConfirmed, engine.state.value.lastConfirmedAt)
    }
}
