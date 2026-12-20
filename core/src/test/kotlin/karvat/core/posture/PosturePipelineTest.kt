package karvat.core.posture

import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.Quality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PosturePipelineTest {

    private val pipeline = PosturePipeline()
    private val defaultBedQuad = BedQuad.fromRect(BedRoi(left = 0.2f, top = 0.1f, right = 0.8f, bottom = 0.9f))
    private val defaultConfig = CameraConfig(bedQuad = defaultBedQuad)

    @Test
    fun `supine body with wide shoulders and centred nose classifies as SUPINE`() {
        val pose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.16f, // shoulderWidth = 0.32 / 0.40 = 0.80 >= 0.50
            hipHalfWidth = 0.10f,
            noseOffsetX = 0.0f
        )

        val observation = pipeline.process(frameWith(pose), defaultConfig)

        assertEquals(Posture.SUPINE, observation.posture)
        assertEquals(Quality.OK, observation.quality)
        assertTrue(observation.confidence >= PostureConfig.MIN_CONFIDENCE)
        assertEquals(1234L, observation.timeMs)
        assertEquals(27, observation.inferenceMs)
        assertEquals("CPU", observation.backend)
    }

    @Test
    fun `side body classifies as SIDE by default and flips LEFT and RIGHT with sideSign`() {
        val pose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.04f, // shoulderWidth = 0.08 / 0.40 = 0.20 < 0.50
            hipHalfWidth = 0.04f,
            noseOffsetX = 0.08f // noseOffset = 0.20
        )

        val sideObs = pipeline.process(frameWith(pose), defaultConfig.copy(reportLeftRight = false))
        assertEquals(Posture.SIDE, sideObs.posture)
        assertEquals(Quality.OK, sideObs.quality)

        val leftObs = pipeline.process(
            frameWith(pose),
            defaultConfig.copy(reportLeftRight = true, sideSign = 1)
        )
        val rightObs = pipeline.process(
            frameWith(pose),
            defaultConfig.copy(reportLeftRight = true, sideSign = -1)
        )

        assertEquals(Posture.LEFT_SIDE, leftObs.posture)
        assertEquals(Quality.OK, leftObs.quality)
        assertEquals(Posture.RIGHT_SIDE, rightObs.posture)
        assertEquals(Quality.OK, rightObs.quality)
    }

    @Test
    fun `low visibility returns UNCLEAR with LOW_VISIBILITY`() {
        val pose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.16f,
            hipHalfWidth = 0.10f,
            noseOffsetX = 0.0f,
            coreVisibility = 0.35f
        )

        val observation = pipeline.process(frameWith(pose), defaultConfig)

        assertEquals(Posture.UNCLEAR, observation.posture)
        assertEquals(Quality.LOW_VISIBILITY, observation.quality)
    }

    @Test
    fun `tiny body returns UNCLEAR with TOO_SMALL`() {
        val pose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.50f,
            torsoLen = 0.05f, // < MIN_TORSO_LEN (0.08)
            shoulderHalfWidth = 0.02f,
            hipHalfWidth = 0.015f,
            noseOffsetX = 0.0f
        )

        val observation = pipeline.process(frameWith(pose), defaultConfig)

        assertEquals(Posture.UNCLEAR, observation.posture)
        assertEquals(Quality.TOO_SMALL, observation.quality)
    }

    @Test
    fun `zero length torso returns null from FeatureExtractor and UNCLEAR TOO_SMALL from pipeline`() {
        val collapsedPose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.50f,
            torsoLen = 0.0f,
            shoulderHalfWidth = 0.0f,
            hipHalfWidth = 0.0f,
            noseOffsetX = 0.0f
        )

        assertNull(FeatureExtractor.extract(collapsedPose))
        val observation = pipeline.process(frameWith(collapsedPose), defaultConfig)
        assertEquals(Posture.UNCLEAR, observation.posture)
        assertEquals(Quality.TOO_SMALL, observation.quality)
    }

    @Test
    fun `person outside bed ROI returns NO_PERSON and person inside ROI is chosen over bystander`() {
        val bystander = buildPose(
            hipMidX = 0.10f, // outside defaultBedRoi.left (0.20)
            hipMidY = 0.50f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.16f,
            hipHalfWidth = 0.10f,
            noseOffsetX = 0.0f,
            coreVisibility = 0.99f
        )
        val patientInBed = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.04f, // SIDE
            hipHalfWidth = 0.04f,
            noseOffsetX = 0.08f,
            coreVisibility = 0.85f
        )

        val onlyBystander = pipeline.process(frameWith(bystander), defaultConfig)
        assertEquals(Posture.NO_PERSON, onlyBystander.posture)
        assertEquals(Quality.NO_PERSON, onlyBystander.quality)

        val both = pipeline.process(
            PoseFrame(timeMs = 100L, poses = listOf(bystander, patientInBed), inferenceMs = 12, backend = "GPU"),
            defaultConfig
        )
        assertEquals(Posture.SIDE, both.posture)
        assertEquals(Quality.OK, both.quality)
        assertEquals("GPU", both.backend)
    }

    @Test
    fun `when multiple people are inside ROI PersonPicker selects highest core visibility`() {
        val lowerVis = buildPose(
            hipMidX = 0.45f,
            hipMidY = 0.65f,
            torsoLen = 0.35f,
            shoulderHalfWidth = 0.12f,
            hipHalfWidth = 0.08f,
            noseOffsetX = 0.0f,
            coreVisibility = 0.60f
        )
        val higherVis = buildPose(
            hipMidX = 0.55f,
            hipMidY = 0.65f,
            torsoLen = 0.35f,
            shoulderHalfWidth = 0.12f,
            hipHalfWidth = 0.08f,
            noseOffsetX = 0.0f,
            coreVisibility = 0.92f
        )

        val picked = PersonPicker.pick(listOf(lowerVis, higherVis), defaultBedQuad)
        assertEquals(higherVis, picked)
    }

    @Test
    fun `features are invariant to translation and uniform scaling and toArray keeps exact order`() {
        val basePose = buildPose(
            hipMidX = 0.40f,
            hipMidY = 0.65f,
            torsoLen = 0.30f,
            shoulderHalfWidth = 0.12f,
            hipHalfWidth = 0.07f,
            noseOffsetX = 0.05f,
            coreVisibility = 0.85f
        )
        val shiftedAndScaled = basePose.map { lm ->
            Landmark(
                x = lm.x * 1.4f + 0.18f,
                y = lm.y * 1.4f - 0.12f,
                visibility = lm.visibility
            )
        }

        val fBase = FeatureExtractor.extract(basePose)
        val fTransformed = FeatureExtractor.extract(shiftedAndScaled)
        assertNotNull(fBase)
        assertNotNull(fTransformed)

        val baseArray = fBase!!.toArray()
        val transformedArray = fTransformed!!.toArray()
        assertEquals(12, baseArray.size)

        for (i in baseArray.indices) {
            assertEquals(baseArray[i], transformedArray[i], 1e-4f, "Feature index $i differed")
        }

        assertEquals(fBase.shoulderWidth, baseArray[0], 1e-6f)
        assertEquals(fBase.hipWidth, baseArray[1], 1e-6f)
        assertEquals(fBase.noseOffset, baseArray[2], 1e-6f)
        assertEquals(fBase.earVisDiff, baseArray[3], 1e-6f)
        assertEquals(fBase.eyeVisDiff, baseArray[4], 1e-6f)
        assertEquals(fBase.shoulderVisDiff, baseArray[5], 1e-6f)
        assertEquals(fBase.hipVisDiff, baseArray[6], 1e-6f)
        assertEquals(fBase.shoulderOrder, baseArray[7], 1e-6f)
        assertEquals(fBase.hipOrder, baseArray[8], 1e-6f)
        assertEquals(fBase.coreVis, baseArray[9], 1e-6f)
        assertEquals(fBase.faceVis, baseArray[10], 1e-6f)
        assertEquals(fBase.torsoAngleDeg, baseArray[11], 1e-6f)
    }

    @Test
    fun `borderline confidence below MIN_CONFIDENCE yields UNCLEAR with LOW_CONFIDENCE`() {
        val borderlinePose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.104f, // shoulderWidth = 0.52 -> conf = 0.5 + 0.02/0.4 = 0.55 < 0.70
            hipHalfWidth = 0.08f,
            noseOffsetX = 0.0f
        )

        val obs = pipeline.process(frameWith(borderlinePose), defaultConfig)
        assertEquals(Posture.UNCLEAR, obs.posture)
        assertEquals(Quality.LOW_CONFIDENCE, obs.quality)
        assertTrue(obs.confidence < PostureConfig.MIN_CONFIDENCE)
        assertNull(obs.suggestedSide)
    }

    @Test
    fun `SIDE output carries best LEFT_SIDE or RIGHT_SIDE suggestion while SUPINE has null suggestion`() {
        val sidePose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.04f,
            hipHalfWidth = 0.04f,
            noseOffsetX = 0.08f
        )
        val sideObs = pipeline.process(
            frameWith(sidePose),
            defaultConfig.copy(reportLeftRight = false, sideSign = 1)
        )
        assertEquals(Posture.SIDE, sideObs.posture)
        assertEquals(Posture.LEFT_SIDE, sideObs.suggestedSide)

        val flippedObs = pipeline.process(
            frameWith(sidePose),
            defaultConfig.copy(reportLeftRight = false, sideSign = -1)
        )
        assertEquals(Posture.SIDE, flippedObs.posture)
        assertEquals(Posture.RIGHT_SIDE, flippedObs.suggestedSide)

        val supinePose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.16f,
            hipHalfWidth = 0.10f,
            noseOffsetX = 0.0f
        )
        val supineObs = pipeline.process(frameWith(supinePose), defaultConfig)
        assertEquals(Posture.SUPINE, supineObs.posture)
        assertNull(supineObs.suggestedSide)
    }

    @Test
    fun `LR classifier uses clamped model minConfidence while RuleClassifier uses PostureConfig`() {
        val baseModelJson = javaClass.getResourceAsStream("/synthetic/posture_lr_synthetic.json")
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: error("Missing /synthetic/posture_lr_synthetic.json")

        val lowThreshModel = LrModel.fromJson(
            baseModelJson.replace("\"min_confidence\": 0.5", "\"min_confidence\": 0.2"),
            allowSynthetic = true
        )
        val highThreshModel = LrModel.fromJson(
            baseModelJson.replace("\"min_confidence\": 0.5", "\"min_confidence\": 0.99"),
            allowSynthetic = true
        )

        assertEquals(0.50f, LrClassifier(lowThreshModel).minConfidence, 1e-6f)
        assertEquals(0.95f, LrClassifier(highThreshModel).minConfidence, 1e-6f)
        assertEquals(PostureConfig.MIN_CONFIDENCE, RuleClassifier().minConfidence, 1e-6f)

        // With threshold clamped at 0.95, an observation below 0.95 is gated as LOW_CONFIDENCE.
        val lrPipelineStrict = PosturePipeline(LrClassifier(highThreshModel))
        val borderlinePose = buildPose(
            hipMidX = 0.50f,
            hipMidY = 0.70f,
            torsoLen = 0.40f,
            shoulderHalfWidth = 0.104f,
            hipHalfWidth = 0.08f,
            noseOffsetX = 0.0f
        )
        val strictObs = lrPipelineStrict.process(frameWith(borderlinePose), defaultConfig)
        if (strictObs.confidence < 0.95f) {
            assertEquals(Posture.UNCLEAR, strictObs.posture)
            assertEquals(Quality.LOW_CONFIDENCE, strictObs.quality)
        }
    }

    private fun frameWith(pose: List<Landmark>): PoseFrame = PoseFrame(
        timeMs = 1234L,
        poses = listOf(pose),
        inferenceMs = 27,
        backend = "CPU"
    )

    private fun buildPose(
        hipMidX: Float,
        hipMidY: Float,
        torsoLen: Float,
        shoulderHalfWidth: Float,
        hipHalfWidth: Float,
        noseOffsetX: Float,
        coreVisibility: Float = 0.90f
    ): List<Landmark> {
        val landmarks = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(x = hipMidX, y = hipMidY, visibility = 0.8f)
        }
        val shoulderMidY = hipMidY - torsoLen
        val headY = shoulderMidY - torsoLen * 0.25f

        landmarks[PoseLandmarkIndex.NOSE] = Landmark(hipMidX + noseOffsetX, headY, 0.95f)
        landmarks[PoseLandmarkIndex.LEFT_EYE] = Landmark(hipMidX + noseOffsetX + 0.02f, headY - 0.01f, 0.92f)
        landmarks[PoseLandmarkIndex.RIGHT_EYE] = Landmark(hipMidX + noseOffsetX - 0.02f, headY - 0.01f, 0.88f)
        landmarks[PoseLandmarkIndex.LEFT_EAR] = Landmark(hipMidX + noseOffsetX + 0.04f, headY, 0.85f)
        landmarks[PoseLandmarkIndex.RIGHT_EAR] = Landmark(hipMidX + noseOffsetX - 0.04f, headY, 0.80f)

        landmarks[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(
            x = hipMidX + shoulderHalfWidth,
            y = shoulderMidY,
            visibility = coreVisibility
        )
        landmarks[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(
            x = hipMidX - shoulderHalfWidth,
            y = shoulderMidY,
            visibility = coreVisibility
        )
        landmarks[PoseLandmarkIndex.LEFT_HIP] = Landmark(
            x = hipMidX + hipHalfWidth,
            y = hipMidY,
            visibility = coreVisibility
        )
        landmarks[PoseLandmarkIndex.RIGHT_HIP] = Landmark(
            x = hipMidX - hipHalfWidth,
            y = hipMidY,
            visibility = coreVisibility
        )
        return landmarks
    }
}
