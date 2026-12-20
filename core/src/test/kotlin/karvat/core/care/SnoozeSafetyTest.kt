package karvat.core.care

import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SnoozeSafetyTest {

    private val demoPlan = CarePlan(patientAlias = "Bed-Demo", intervalMin = 120, graceMin = 15, demoMode = true)
    private val carePlan = CarePlan(patientAlias = "Bed-Care", intervalMin = 120, graceMin = 15, demoMode = false)

    @Test
    fun `snooze is ignored and returns false before DUE reminder is active`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        engine.start(Posture.SUPINE)

        assertFalse(engine.state.value.canSnooze())
        assertFalse(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))
        assertNull(engine.state.value.snoozedUntil)
        assertEquals(0, engine.state.value.snoozeCount)
    }

    @Test
    fun `expiry re-alerts same level and waits one normal step gap before escalating`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        engine.start(Posture.SUPINE)

        // Become DUE with L1 at t = 30s.
        clock.advance(CareConfig.DEMO_INTERVAL)
        engine.onTick()
        assertEquals(1, engine.state.value.alertLevel)
        val originalDueAt = engine.state.value.dueAt

        // Snooze 10s (demo short) -> ends at 40s.
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))
        assertTrue(engine.state.value.isSnoozedAt(clock.now()))
        assertEquals(originalDueAt, engine.state.value.dueAt) // NEVER resets clock!

        // At 39s: still snoozed.
        clock.advance(9_000L)
        engine.onTick()
        assertTrue(engine.state.value.isSnoozedAt(clock.now()))

        // At 40s: snooze expires -> re-alerts L1 (NOT L2!) and clears snoozedUntil.
        clock.advance(1_000L)
        engine.onTick()
        assertNull(engine.state.value.snoozedUntil)
        assertEquals(1, engine.state.value.alertLevel)

        // 5s later (less than 10s ALERT_L2_AFTER_DEMO gap from snooze end): still L1.
        clock.advance(5_000L)
        engine.onTick()
        assertEquals(1, engine.state.value.alertLevel)

        // At 50s (full 10s gap after snooze end): escalates to L2 (no back-to-back jump).
        clock.advance(5_000L)
        engine.onTick()
        assertEquals(2, engine.state.value.alertLevel)
    }

    @Test
    fun `cap of 2 snoozes and total limit block the 3rd snooze`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        engine.start(Posture.SUPINE)

        clock.advance(CareConfig.DEMO_INTERVAL)
        engine.onTick()

        // Snooze #1 (10s).
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))
        assertEquals(1, engine.state.value.snoozeCount)
        assertFalse(engine.state.value.isSnoozeLimitReached)

        // Wait for expiry, then snooze #2 (20s).
        clock.advance(CareConfig.SNOOZE_SHORT_DEMO_MS)
        engine.onTick()
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_LONG_DEMO_MS))
        assertEquals(2, engine.state.value.snoozeCount)
        assertTrue(engine.state.value.isSnoozeLimitReached)

        // Snooze #3 is blocked.
        clock.advance(CareConfig.SNOOZE_LONG_DEMO_MS)
        engine.onTick()
        assertFalse(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))
        assertNull(engine.state.value.snoozedUntil)
    }

    @Test
    fun `choosing snooze again replaces current snooze from now and respects total cap`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, carePlan)
        engine.start(Posture.SUPINE)

        clock.advance(120 * CareConfig.MS_PER_MINUTE)
        engine.onTick()

        // First snooze: 10 min (10 min of 15 min cap).
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_LONG_CARE_MS))
        val firstStart = clock.now()
        assertEquals(firstStart + 10 * CareConfig.MS_PER_MINUTE, engine.state.value.snoozedUntil)

        // After 2 min used, replace with 10 min -> remaining cap is 13 min, so 10 min fits from now.
        clock.advance(2 * CareConfig.MS_PER_MINUTE)
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_LONG_CARE_MS))
        assertEquals(clock.now() + 10 * CareConfig.MS_PER_MINUTE, engine.state.value.snoozedUntil)
        assertEquals(2, engine.state.value.snoozeCount)
        assertTrue(engine.state.value.isSnoozeLimitReached)
    }

    @Test
    fun `cancelSnooze immediately re-alerts at same level without resetting clock`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        engine.start(Posture.SUPINE)

        clock.advance(CareConfig.DEMO_INTERVAL + CareConfig.ALERT_L2_AFTER_DEMO)
        engine.onTick() // L1
        clock.advance(CareConfig.ALERT_L2_AFTER_DEMO)
        engine.onTick() // L2
        assertEquals(2, engine.state.value.alertLevel)
        val originalDueAt = engine.state.value.dueAt

        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_LONG_DEMO_MS))
        assertTrue(engine.state.value.isSnoozedAt(clock.now()))

        clock.advance(3_000L)
        assertTrue(engine.cancelSnooze())
        assertNull(engine.state.value.snoozedUntil)
        assertEquals(2, engine.state.value.alertLevel)
        assertEquals(originalDueAt, engine.state.value.dueAt)
    }

    @Test
    fun `manualTurn pause and clearSnooze clear active snooze and resume does not restore it`() {
        val clock = FakeClock(start = 0L)
        val engine = CareEngine(clock, demoPlan)
        engine.start(Posture.SUPINE)
        clock.advance(CareConfig.DEMO_INTERVAL)
        engine.onTick()

        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))
        engine.pause()
        assertNull(engine.state.value.snoozedUntil)
        assertEquals(0, engine.state.value.snoozeCount)
        engine.resume()
        assertNull(engine.state.value.snoozedUntil)

        // Manual turn also clears snooze.
        clock.advance(1_000L)
        engine.onTick()
        assertTrue(engine.snoozeForMs(CareConfig.SNOOZE_SHORT_DEMO_MS))
        engine.manualTurn(Posture.LEFT_SIDE)
        assertNull(engine.state.value.snoozedUntil)
        assertEquals(0, engine.state.value.snoozeCount)
    }

    @Test
    fun `restart restore keeps active snooze and clears expired snooze`() {
        val clock = FakeClock(start = 100_000L)
        val savedActive = CareState(
            type = CareStateType.DUE,
            currentPosture = Posture.SUPINE,
            lastConfirmedAt = 0L,
            dueAt = CareConfig.DEMO_INTERVAL,
            alertLevel = 2,
            snoozedUntil = 110_000L,
            snoozeCount = 1,
            snoozeTotalMs = 10_000L,
            demoMode = true
        )
        val activeEngine = CareEngine(clock, demoPlan, initialState = savedActive)
        assertNotNull(activeEngine.state.value.snoozedUntil)
        assertEquals(110_000L, activeEngine.state.value.snoozedUntil)

        val savedExpired = savedActive.copy(snoozedUntil = 99_000L)
        val expiredEngine = CareEngine(clock, demoPlan, initialState = savedExpired)
        assertNull(expiredEngine.state.value.snoozedUntil)
    }
}
