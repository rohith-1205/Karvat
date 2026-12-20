package karvat.core.posture

import karvat.core.care.CareEngine
import karvat.core.care.CareStateType
import karvat.core.model.CarePlan
import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import karvat.core.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostureStabilityTest {

    @Test
    fun `CircularStats treats wrap-around angles 170 -175 178 as close and normalizes to plus-minus 180`() {
        assertEquals(-170f, CircularStats.normalizeAngleDeg(190f), 1e-4f)
        assertEquals(170f, CircularStats.normalizeAngleDeg(-190f), 1e-4f)
        assertEquals(0f, CircularStats.normalizeAngleDeg(360f), 1e-4f)
        assertEquals(180f, CircularStats.normalizeAngleDeg(180f), 1e-4f)
        assertEquals(180f, CircularStats.normalizeAngleDeg(-180f), 1e-4f)

        val seamAngles = listOf(170f, -175f, 178f)
        val medoid = CircularStats.circularMedoidDeg(seamAngles)
        val stdDeg = CircularStats.circularStdDevDeg(seamAngles)
        assertEquals(178f, medoid!!, 1e-4f)
        assertNotNull(stdDeg)
        assertTrue(stdDeg!! < 10f, "Expected tight wrap-around std-dev < 10 deg, got $stdDeg")
    }

    @Test
    fun `fewer than 3 fresh valid angles return UNCLEAR Settling`() {
        val stabilizer = PostureStabilizer()
        val r1 = stabilizer.update3d(0f, 0.90f, 1_000L, sideSign = 1, reportLeftRight = true, hasSupineRef = true)
        assertEquals(Posture.UNCLEAR, r1.posture)
        assertEquals(PostureStabilizer.REASON_SETTLING, r1.reason)
        assertEquals(1, r1.bufferSize)

        val r2 = stabilizer.update3d(2f, 0.90f, 2_000L, sideSign = 1, reportLeftRight = true, hasSupineRef = true)
        assertEquals(Posture.UNCLEAR, r2.posture)
        assertEquals(PostureStabilizer.REASON_SETTLING, r2.reason)
        assertEquals(2, r2.bufferSize)

        val r3 = stabilizer.update3d(1f, 0.90f, 3_000L, sideSign = 1, reportLeftRight = true, hasSupineRef = true)
        assertEquals(Posture.SUPINE, r3.posture)
        assertNull(r3.reason)
        assertEquals(3, r3.bufferSize)
    }

    @Test
    fun `buffer survives one invalid frame and clears on 3 consecutive invalid or over 5s gap or explicit resets`() {
        val stabilizer = PostureStabilizer()

        // Prime buffer with 3 steady SUPINE frames.
        stabilizer.update3d(0f, 0.90f, 1_000L, 1, true, true)
        stabilizer.update3d(1f, 0.90f, 2_000L, 1, true, true)
        val primed = stabilizer.update3d(2f, 0.90f, 3_000L, 1, true, true)
        assertEquals(Posture.SUPINE, primed.posture)
        assertEquals(3, primed.bufferSize)

        // Single invalid frame must NOT clear the buffer.
        val oneBad = stabilizer.update3d(null, 0.90f, 4_000L, 1, true, true)
        assertEquals(Posture.UNCLEAR, oneBad.posture)
        assertEquals(3, oneBad.bufferSize)
        assertFalse(oneBad.isStale)

        // Next valid frame immediately recovers SUPINE (no re-settling needed).
        val recovered = stabilizer.update3d(1f, 0.90f, 5_000L, 1, true, true)
        assertEquals(Posture.SUPINE, recovered.posture)
        assertEquals(4, recovered.bufferSize)

        // 3 consecutive invalid frames clear the buffer.
        stabilizer.update3d(null, 0.90f, 6_000L, 1, true, true)
        stabilizer.update3d(null, 0.90f, 7_000L, 1, true, true)
        val thirdBad = stabilizer.update3d(null, 0.90f, 8_000L, 1, true, true)
        assertEquals(0, thirdBad.bufferSize)
        assertTrue(thirdBad.isStale)

        // Monotonic gap > 5 s clears the buffer.
        stabilizer.update3d(0f, 0.90f, 10_000L, 1, true, true)
        stabilizer.update3d(0f, 0.90f, 11_000L, 1, true, true)
        stabilizer.update3d(0f, 0.90f, 12_000L, 1, true, true)
        val afterGap = stabilizer.update3d(0f, 0.90f, 18_000L, 1, true, true)
        assertEquals(Posture.UNCLEAR, afterGap.posture)
        assertEquals(PostureStabilizer.REASON_SETTLING, afterGap.reason)
        assertEquals(1, afterGap.bufferSize)

        // Explicit resets clear buffer and require settling again.
        for (resetAction in listOf(
            { stabilizer.onPatientChanged() },
            { stabilizer.onTrackingLost() },
            { stabilizer.onCalibrationChanged() }
        )) {
            stabilizer.update3d(0f, 0.90f, 20_000L, 1, true, true)
            stabilizer.update3d(0f, 0.90f, 21_000L, 1, true, true)
            stabilizer.update3d(0f, 0.90f, 22_000L, 1, true, true)
            resetAction()
            val afterReset = stabilizer.update3d(0f, 0.90f, 23_000L, 1, true, true)
            assertEquals(Posture.UNCLEAR, afterReset.posture)
            assertEquals(PostureStabilizer.REASON_SETTLING, afterReset.reason)
            assertEquals(1, afterReset.bufferSize)
        }
    }

    @Test
    fun `hysteresis keeps previous stable class inside 35 to 55 gap and returns UNCLEAR without previous class`() {
        val stabilizer = PostureStabilizer()

        // No previous class in 35..55 gap -> UNCLEAR.
        stabilizer.update3d(42f, 0.90f, 1_000L, 1, true, true)
        stabilizer.update3d(42f, 0.90f, 2_000L, 1, true, true)
        val noPrev = stabilizer.update3d(42f, 0.90f, 3_000L, 1, true, true)
        assertEquals(Posture.UNCLEAR, noPrev.posture)

        // Establish SUPINE first, then drift into 36 deg -> keeps SUPINE.
        stabilizer.onCalibrationChanged()
        repeat(5) { i ->
            stabilizer.update3d(5f, 0.90f, 10_000L + i * 1_000L, 1, true, true)
        }
        val holdSupine = (0..4).map { i ->
            stabilizer.update3d(36f, 0.90f, 15_000L + i * 1_000L, 1, true, true)
        }.last()
        assertEquals(Posture.SUPINE, holdSupine.posture)

        // Establish LEFT_SIDE at 80 deg, then drift to 54 deg -> keeps LEFT_SIDE.
        stabilizer.onCalibrationChanged()
        repeat(5) { i ->
            stabilizer.update3d(80f, 0.90f, 25_000L + i * 1_000L, 1, true, true)
        }
        val holdLeft = (0..4).map { i ->
            stabilizer.update3d(54f, 0.90f, 30_000L + i * 1_000L, 1, true, true)
        }.last()
        assertEquals(Posture.LEFT_SIDE, holdLeft.posture)
    }

    @Test
    fun `blanket-like noisy roll returns UNCLEAR and does not trigger ChangeDetected or reset CareEngine clock`() {
        val clock = FakeClock(start = 0L)
        val plan = CarePlan(patientAlias = "Bed 1", intervalMin = 120, graceMin = 15, demoMode = true)
        val engine = CareEngine(clock = clock, plan = plan)
        engine.start(Posture.SUPINE)
        val initialLastConfirmed = engine.state.value.lastConfirmedAt
        val initialDueAt = engine.state.value.dueAt

        val stabilizer = PostureStabilizer()
        // High visibility (mimicking MediaPipe guessing under a blanket) but noisy roll std-dev > 20 deg.
        val noisyRolls = listOf(10f, 65f, -20f, 80f, 5f, 70f, -15f, 85f, 12f, 75f)
        for ((idx, angle) in noisyRolls.withIndex()) {
            val nowMs = (idx + 1) * 1_000L
            clock.advance(nowMs - clock.now())
            val result = stabilizer.update3d(angle, 0.85f, nowMs, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
            if (idx >= 2) {
                assertEquals(Posture.UNCLEAR, result.posture)
                assertEquals(PostureStabilizer.REASON_COVERED_OR_UNSTEADY, result.reason)
            }
            engine.onObservation(
                PostureObservation(
                    timeMs = nowMs,
                    posture = result.posture,
                    confidence = result.confidence,
                    quality = result.quality,
                    inferenceMs = 20,
                    backend = "CPU",
                    suggestedSide = result.suggestedSide
                )
            )
            assertTrue(engine.state.value.type != CareStateType.CHANGE_DETECTED)
            assertEquals(initialLastConfirmed, engine.state.value.lastConfirmedAt)
            assertEquals(initialDueAt, engine.state.value.dueAt)
        }
    }

    @Test
    fun `DisplayPostureTracker holds LEFT on single UNCLEAR and shows Unclear plus Last stable after 4 UNCLEAR`() {
        val tracker = DisplayPostureTracker()
        val leftObs = PostureObservation(1_000L, Posture.LEFT_SIDE, 0.95f, Quality.OK, 20, "CPU")
        val unclearObs = PostureObservation(3_000L, Posture.UNCLEAR, 0f, Quality.LOW_CONFIDENCE, 20, "CPU")

        tracker.update(leftObs, CareStateType.MONITORING, Posture.LEFT_SIDE, null, 1_000L)
        tracker.update(leftObs, CareStateType.MONITORING, Posture.LEFT_SIDE, null, 2_000L)

        // Single brief UNCLEAR keeps showing LEFT, dimmed with low-confidence dot.
        val briefUnclear = tracker.update(
            unclearObs,
            CareStateType.MONITORING,
            Posture.LEFT_SIDE,
            PostureStabilizer.REASON_COVERED_OR_UNSTEADY,
            3_000L
        )
        assertEquals(Posture.LEFT_SIDE, briefUnclear.nowSeeingPosture)
        assertTrue(briefUnclear.isDimmedLowConfidence)
        assertTrue(briefUnclear.showLowConfidenceDot)

        // Recover to LEFT -> full brightness, dot cleared.
        tracker.update(leftObs, CareStateType.MONITORING, Posture.LEFT_SIDE, null, 4_000L)
        val backToLeft = tracker.update(leftObs, CareStateType.MONITORING, Posture.LEFT_SIDE, null, 5_000L)
        assertEquals(Posture.LEFT_SIDE, backToLeft.nowSeeingPosture)
        assertFalse(backToLeft.isDimmedLowConfidence)
        assertFalse(backToLeft.showLowConfidenceDot)

        // 4 consecutive UNCLEAR frames -> shows Unclear + Last stable: Left.
        var lastSnap: DisplayPostureSnapshot? = null
        repeat(4) { i ->
            lastSnap = tracker.update(
                unclearObs,
                CareStateType.MONITORING,
                Posture.LEFT_SIDE,
                PostureStabilizer.REASON_COVERED_OR_UNSTEADY,
                6_000L + i * 1_000L
            )
        }
        assertEquals(Posture.UNCLEAR, lastSnap!!.nowSeeingPosture)
        assertTrue(lastSnap!!.nowSeeingLabel.startsWith("Unclear —"))
        assertEquals(Posture.LEFT_SIDE, lastSnap!!.lastStablePosture)
    }

    @Test
    fun `steady side after a turn settles within 5 samples`() {
        val stabilizer = PostureStabilizer()
        // Start steady SUPINE (buffer full of 0 deg).
        repeat(5) { i ->
            stabilizer.update3d(0f, 0.90f, i * 1_000L, sideSign = 1, reportLeftRight = true, hasSupineRef = true)
        }
        // Now patient turns steadily to LEFT_SIDE (85 deg).
        var samplesUntilLeft: Int? = null
        for (sample in 1..5) {
            val result = stabilizer.update3d(
                rollDeg = 85f,
                coreMinVisPres = 0.90f,
                monotonicTimeMs = (5 + sample) * 1_000L,
                sideSign = 1,
                reportLeftRight = true,
                hasSupineRef = true
            )
            if (result.posture == Posture.LEFT_SIDE && samplesUntilLeft == null) {
                samplesUntilLeft = sample
            }
        }
        // Expected: with a 5-sample buffer of [0,0,85,85,85], circular std-dev drops once all 5
        // samples agree (at sample 5), so the steady side is reported within 5 samples.
        assertNotNull(samplesUntilLeft, "Expected LEFT_SIDE within 5 steady samples after turn")
        assertTrue(samplesUntilLeft!! <= 5)
    }

    @Test
    fun `Check left side rejects one noisy 50 deg frame and accepts 2 s steady at 70 deg`() {
        val check = LeftSideCalibrationCheck()
        check.offer(rollDeg = 50f, coreMinVisPres = 0.90f, monotonicTimeMs = 1_000L)
        val noisyResult = check.evaluate(nowMonotonicMs = 1_000L)
        assertFalse(noisyResult.accepted)
        assertEquals("Lie on your LEFT side and hold still", noisyResult.message)

        // Low roll (< 45 deg) asks user to lie on their left side first.
        val lowCheck = LeftSideCalibrationCheck()
        lowCheck.offer(rollDeg = 15f, coreMinVisPres = 0.90f, monotonicTimeMs = 1_000L)
        assertEquals("Lie on your LEFT side first", lowCheck.evaluate(1_000L).message)

        // Steady 70 deg spanning >= 2 s with >= 3 samples is accepted.
        val steadyCheck = LeftSideCalibrationCheck()
        steadyCheck.offer(rollDeg = 69f, coreMinVisPres = 0.90f, monotonicTimeMs = 1_000L)
        steadyCheck.offer(rollDeg = 71f, coreMinVisPres = 0.90f, monotonicTimeMs = 2_000L)
        steadyCheck.offer(rollDeg = 70f, coreMinVisPres = 0.90f, monotonicTimeMs = 3_000L)
        val accepted = steadyCheck.evaluate(nowMonotonicMs = 3_000L)
        assertTrue(accepted.accepted)
        assertEquals(1, accepted.suggestedSideSign)
    }

    @Test
    fun `care-mode cadence 5050 ms settles to SUPINE and SIDE after 3 frames`() {
        val stabilizer = PostureStabilizer()
        stabilizer.setSampleIntervalMs(5_000L)

        val r1 = stabilizer.update3d(0f, 0.90f, 1_000L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        assertEquals(PostureStabilizer.REASON_SETTLING, r1.reason)
        val r2 = stabilizer.update3d(2f, 0.90f, 6_050L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        assertEquals(PostureStabilizer.REASON_SETTLING, r2.reason)
        val r3 = stabilizer.update3d(1f, 0.90f, 11_100L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        assertEquals(Posture.SUPINE, r3.posture)
        assertNull(r3.reason)
        assertEquals(3, r3.bufferSize)

        stabilizer.onCalibrationChanged()
        val s1 = stabilizer.update3d(88f, 0.90f, 20_000L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        assertEquals(PostureStabilizer.REASON_SETTLING, s1.reason)
        stabilizer.update3d(90f, 0.90f, 25_050L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        val s3 = stabilizer.update3d(89f, 0.90f, 30_100L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        assertEquals(Posture.SIDE, s3.posture)
        assertNull(s3.reason)
        assertEquals(3, s3.bufferSize)
    }

    @Test
    fun `thermal cadence 10100 ms settles after 3 frames`() {
        val stabilizer = PostureStabilizer()
        stabilizer.setSampleIntervalMs(10_000L)

        stabilizer.update3d(0f, 0.90f, 1_000L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        stabilizer.update3d(3f, 0.90f, 11_100L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        val r3 = stabilizer.update3d(2f, 0.90f, 21_200L, sideSign = 1, reportLeftRight = false, hasSupineRef = true)
        assertEquals(Posture.SUPINE, r3.posture)
        assertNull(r3.reason)
        assertEquals(3, r3.bufferSize)
    }

    @Test
    fun `single NO_PERSON keeps buffer and display label while 3 consecutive NO_PERSON clear both`() {
        val pipeline = PosturePipeline()
        pipeline.setSampleIntervalMs(5_000L)
        val tracker = DisplayPostureTracker()
        tracker.setSampleIntervalMs(5_000L)

        val config = CameraConfig(
            bedQuad = BedQuad.fromRect(BedRoi(0.1f, 0.1f, 0.9f, 0.9f)),
            supineNormalRef = Vec3(0f, -1f, 0f),
            reportLeftRight = false
        )
        val supineFrame = { tMs: Long ->
            val pose = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) { Landmark(0.5f, 0.5f, 0.95f) }
            pose[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(0.35f, 0.35f, 0.95f)
            pose[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(0.65f, 0.35f, 0.95f)
            pose[PoseLandmarkIndex.LEFT_HIP] = Landmark(0.40f, 0.70f, 0.95f)
            pose[PoseLandmarkIndex.RIGHT_HIP] = Landmark(0.60f, 0.70f, 0.95f)

            val world = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) { Landmark(x = 0f, y = 0f, visibility = 0.95f, z = 0f, presence = 0.95f) }
            world[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(x = -0.20f, y = 0f, visibility = 0.95f, z = 0f, presence = 0.95f)
            world[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(x = 0.20f, y = 0f, visibility = 0.95f, z = 0f, presence = 0.95f)
            world[PoseLandmarkIndex.LEFT_HIP] = Landmark(x = -0.15f, y = 0f, visibility = 0.95f, z = 0.45f, presence = 0.95f)
            world[PoseLandmarkIndex.RIGHT_HIP] = Landmark(x = 0.15f, y = 0f, visibility = 0.95f, z = 0.45f, presence = 0.95f)
            PoseFrame(timeMs = tMs, poses = listOf(pose), worldPoses = listOf(world), inferenceMs = 15, backend = "CPU")
        }
        val emptyFrame = { tMs: Long ->
            PoseFrame(timeMs = tMs, poses = emptyList(), worldPoses = emptyList(), inferenceMs = 10, backend = "CPU")
        }

        // Prime 3 steady SUPINE frames at care-mode cadence (5_050 ms).
        var eval = pipeline.evaluate(supineFrame(1_000L), config)
        tracker.update(eval.observation, CareStateType.MONITORING, Posture.SUPINE, eval.unclearReason, 1_000L)
        eval = pipeline.evaluate(supineFrame(6_050L), config)
        tracker.update(eval.observation, CareStateType.MONITORING, Posture.SUPINE, eval.unclearReason, 6_050L)
        eval = pipeline.evaluate(supineFrame(11_100L), config)
        val primedDisplay = tracker.update(eval.observation, CareStateType.MONITORING, Posture.SUPINE, eval.unclearReason, 11_100L)
        assertEquals(Posture.SUPINE, eval.observation.posture)
        assertEquals(3, eval.bufferSize)
        assertEquals(Posture.SUPINE, primedDisplay.nowSeeingPosture)

        // One NO_PERSON frame keeps stabilizer buffer and holds displayed label dimmed.
        val oneEmpty = pipeline.evaluate(emptyFrame(16_150L), config)
        val oneEmptyDisplay = tracker.update(oneEmpty.observation, CareStateType.MONITORING, Posture.SUPINE, oneEmpty.unclearReason, 16_150L)
        assertEquals(Posture.NO_PERSON, oneEmpty.observation.posture)
        assertEquals(3, oneEmpty.bufferSize)
        assertEquals(1, oneEmpty.consecutiveInvalid)
        assertEquals(Posture.SUPINE, oneEmptyDisplay.nowSeeingPosture)
        assertTrue(oneEmptyDisplay.isDimmedLowConfidence)
        assertTrue(oneEmptyDisplay.showLowConfidenceDot)

        // Next valid frame immediately returns SUPINE (no re-settling).
        val recovered = pipeline.evaluate(supineFrame(21_200L), config)
        assertEquals(Posture.SUPINE, recovered.observation.posture)
        assertEquals(4, recovered.bufferSize)
        assertEquals(0, recovered.consecutiveInvalid)

        // 3 consecutive NO_PERSON frames clear buffer and clear display label.
        var emptyEval = pipeline.evaluate(emptyFrame(26_250L), config)
        tracker.update(emptyEval.observation, CareStateType.MONITORING, Posture.SUPINE, emptyEval.unclearReason, 26_250L)
        emptyEval = pipeline.evaluate(emptyFrame(31_300L), config)
        tracker.update(emptyEval.observation, CareStateType.MONITORING, Posture.SUPINE, emptyEval.unclearReason, 31_300L)
        emptyEval = pipeline.evaluate(emptyFrame(36_350L), config)
        val clearedDisplay = tracker.update(emptyEval.observation, CareStateType.MONITORING, Posture.SUPINE, emptyEval.unclearReason, 36_350L)
        assertEquals(0, emptyEval.bufferSize)
        assertEquals(3, emptyEval.consecutiveInvalid)
        assertEquals(Posture.UNCLEAR, clearedDisplay.nowSeeingPosture)
        assertTrue(clearedDisplay.nowSeeingLabel.startsWith("Unclear —"))
    }
}
