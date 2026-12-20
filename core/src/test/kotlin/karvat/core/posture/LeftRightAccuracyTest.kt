package karvat.core.posture

import karvat.core.model.Landmark
import karvat.core.model.Posture
import karvat.core.model.Quality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LeftRightAccuracyTest {

    private fun worldPose(
        leftShoulder: Vec3,
        rightShoulder: Vec3,
        leftHip: Vec3,
        rightHip: Vec3,
        headPos: Vec3,
        headVis: Float = 0.90f,
        coreVis: Float = 0.95f
    ): List<Landmark> {
        val list = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(0f, 0f, 0f, 0f, 0f)
        }
        list[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(leftShoulder.x, leftShoulder.y, coreVis, leftShoulder.z, coreVis)
        list[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(rightShoulder.x, rightShoulder.y, coreVis, rightShoulder.z, coreVis)
        list[PoseLandmarkIndex.LEFT_HIP] = Landmark(leftHip.x, leftHip.y, coreVis, leftHip.z, coreVis)
        list[PoseLandmarkIndex.RIGHT_HIP] = Landmark(rightHip.x, rightHip.y, coreVis, rightHip.z, coreVis)
        for (idx in listOf(
            PoseLandmarkIndex.NOSE,
            PoseLandmarkIndex.LEFT_EYE,
            PoseLandmarkIndex.RIGHT_EYE,
            PoseLandmarkIndex.LEFT_EAR,
            PoseLandmarkIndex.RIGHT_EAR
        )) {
            list[idx] = Landmark(headPos.x, headPos.y, headVis, headPos.z, headVis)
        }
        return list
    }

    @Test
    fun `faceFront flips swapped left-right shoulder normal so roll sign matches unswapped`() {
        // Patient lying on their back as supine reference: spine along -Z, chest normal along +Y.
        val supineRef = Vec3(0f, 1f, 0f)

        // Left-side pose: shoulders stacked along Y, true faceFront points along +X (toward viewer's right).
        // Unswapped: across = LS - RS = (0, 0.4, 0), spine = (0, 0, -0.45), across x spine = (-0.18, 0, 0) -> opposite face!
        // Note: choose LS=(0,-0.2,-0.45), RS=(0,0.2,-0.45) so unswapped across x spine = (+0.18,0,0) aligns with faceFront=(+0.2,0,-0.5).
        val unswapped = worldPose(
            leftShoulder = Vec3(0f, -0.20f, -0.45f),
            rightShoulder = Vec3(0f, 0.20f, -0.45f),
            leftHip = Vec3(0f, -0.15f, 0f),
            rightHip = Vec3(0f, 0.15f, 0f),
            headPos = Vec3(0.25f, 0f, -0.55f),
            headVis = 0.85f
        )
        val swapped = worldPose(
            leftShoulder = Vec3(0f, 0.20f, -0.45f), // swapped!
            rightShoulder = Vec3(0f, -0.20f, -0.45f), // swapped!
            leftHip = Vec3(0f, 0.15f, 0f),
            rightHip = Vec3(0f, -0.15f, 0f),
            headPos = Vec3(0.25f, 0f, -0.55f),
            headVis = 0.85f
        )

        val unswappedRoll = TorsoOrientation.rollDegreesChecked(unswapped, supineRef)!!
        val swappedRoll = TorsoOrientation.rollDegreesChecked(swapped, supineRef)!!

        assertFalse(unswappedRoll.normalFlipped)
        assertTrue(swappedRoll.normalFlipped)
        assertEquals(unswappedRoll.rollDeg, swappedRoll.rollDeg, 1e-3f)
    }

    @Test
    fun `unusable face landmarks leave chest normal unchanged and supine is unaffected`() {
        val supineRef = Vec3(0f, 1f, 0f)
        val swappedHiddenFace = worldPose(
            leftShoulder = Vec3(0f, 0.20f, -0.45f),
            rightShoulder = Vec3(0f, -0.20f, -0.45f),
            leftHip = Vec3(0f, 0.15f, 0f),
            rightHip = Vec3(0f, -0.15f, 0f),
            headPos = Vec3(0.25f, 0f, -0.55f),
            headVis = 0.10f // below MIN_HEAD_VIS_PRES (0.30)
        )
        val checkedHidden = TorsoOrientation.chestNormalChecked(swappedHiddenFace)!!
        assertFalse(checkedHidden.flipped)
        assertEquals(0f, checkedHidden.headVisPres, 1e-5f)

        val supine = worldPose(
            leftShoulder = Vec3(0.20f, 0f, -0.45f),
            rightShoulder = Vec3(-0.20f, 0f, -0.45f),
            leftHip = Vec3(0.15f, 0f, 0f),
            rightHip = Vec3(-0.15f, 0f, 0f),
            headPos = Vec3(0f, 0.22f, -0.55f),
            headVis = 0.90f
        )
        val checkedSupine = TorsoOrientation.rollDegreesChecked(supine, supineRef)!!
        assertFalse(checkedSupine.normalFlipped)
        assertEquals(0f, checkedSupine.rollDeg, 1e-3f)
    }

    @Test
    fun `RollReferenceClassifier handles asymmetric refs hysteresis prone and reportLeftRight off`() {
        val leftRef = 70f
        val rightRef = -105f

        val leftHit = RollReferenceClassifier.classify(72f, leftRef, rightRef, reportLeftRight = true)
        assertEquals(Posture.LEFT_SIDE, leftHit.posture)
        assertEquals(Quality.OK, leftHit.quality)
        assertTrue(leftHit.confidence >= 0.85f)

        val rightHit = RollReferenceClassifier.classify(-100f, leftRef, rightRef, reportLeftRight = true)
        assertEquals(Posture.RIGHT_SIDE, rightHit.posture)
        assertEquals(Quality.OK, rightHit.quality)

        // reportLeftRight = false reports SIDE while still populating suggestedSide.
        val sideOnly = RollReferenceClassifier.classify(-100f, leftRef, rightRef, reportLeftRight = false)
        assertEquals(Posture.SIDE, sideOnly.posture)
        assertEquals(Posture.RIGHT_SIDE, sideOnly.suggestedSide)

        // Between BACK (0°) and LEFT (70°): at 35° (margin 0° < 20°), no previous -> UNCLEAR.
        val betweenNoPrev = RollReferenceClassifier.classify(35f, leftRef, rightRef, reportLeftRight = true, previousStableClass = null)
        assertEquals(Posture.UNCLEAR, betweenNoPrev.posture)

        // With previousStableClass = LEFT_SIDE, distance 35° <= 55° holds LEFT_SIDE with lower confidence.
        val betweenHeld = RollReferenceClassifier.classify(35f, leftRef, rightRef, reportLeftRight = true, previousStableClass = Posture.LEFT_SIDE)
        assertEquals(Posture.LEFT_SIDE, betweenHeld.posture)
        assertTrue(betweenHeld.confidence < leftHit.confidence)

        // Prone (180°): far from every ref -> UNCLEAR.
        val prone = RollReferenceClassifier.classify(180f, leftRef, rightRef, reportLeftRight = true)
        assertEquals(Posture.UNCLEAR, prone.posture)
    }

    @Test
    fun `SidePositionRecorder deduplicates timestamps and enforces plain-language failure rules`() {
        val recorder = SidePositionRecorder()
        // Duplicate timestamp offered 5 times counts as only 1 distinct sample.
        repeat(5) {
            val p = recorder.offer(rollDeg = 82f, coreMinVisPres = 0.90f, monotonicTimeMs = 1_000L)
            assertEquals(1, p.distinctSampleCount)
            assertFalse(p.accepted)
        }
        // Feed 5 more distinct frames spanning >= 3 s.
        var last = recorder.offer(rollDeg = 83f, coreMinVisPres = 0.90f, monotonicTimeMs = 1_600L)
        last = recorder.offer(rollDeg = 81f, coreMinVisPres = 0.90f, monotonicTimeMs = 2_200L)
        last = recorder.offer(rollDeg = 82f, coreMinVisPres = 0.90f, monotonicTimeMs = 2_800L)
        last = recorder.offer(rollDeg = 84f, coreMinVisPres = 0.90f, monotonicTimeMs = 3_400L)
        last = recorder.offer(rollDeg = 82f, coreMinVisPres = 0.90f, monotonicTimeMs = 4_100L)
        assertTrue(last.accepted)
        assertEquals(6, last.distinctSampleCount)
        assertEquals(82f, last.savedRefDeg!!, 2f)

        // Reject too small angle (< 40°).
        recorder.reset()
        for (i in 0 until 6) {
            recorder.offer(rollDeg = 20f, coreMinVisPres = 0.90f, monotonicTimeMs = i * 700L)
        }
        assertEquals(SidePositionRecorder.MSG_NOT_TURNED_ENOUGH, recorder.evaluate().errorMessage)

        // Reject same-sign / < 70° separated right side.
        recorder.reset()
        for (i in 0 until 6) {
            recorder.offer(rollDeg = 75f, coreMinVisPres = 0.90f, monotonicTimeMs = i * 700L, otherSideRefDeg = 82f)
        }
        assertEquals(SidePositionRecorder.MSG_SIDES_TOO_SIMILAR, recorder.evaluate(otherSideRefDeg = 82f).errorMessage)

        // Reject low visibility.
        recorder.reset()
        recorder.offer(rollDeg = 80f, coreMinVisPres = 0.20f, monotonicTimeMs = 1_000L)
        assertEquals(SidePositionRecorder.MSG_BODY_NOT_VISIBLE, recorder.evaluate().errorMessage)
        assertNull(recorder.evaluate().savedRefDeg)
    }
}
