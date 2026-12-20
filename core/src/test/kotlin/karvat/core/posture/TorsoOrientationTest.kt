package karvat.core.posture

import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.Quality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.cos
import kotlin.math.sin

class TorsoOrientationTest {

    private val pipeline = PosturePipeline()
    private val bedQuad = BedQuad.fromRect(BedRoi(left = 0.1f, top = 0.1f, right = 0.9f, bottom = 0.9f))

    @Test
    fun `foot of bed foreshortened side-lying pose with stacked shoulders is SIDE not SUPINE in 2D fallback`() {
        // From the foot of the bed, torso is heavily foreshortened (0.12) while stacked
        // side-lying shoulders have a large 2D hypot() along the body axis (0.18).
        val pose = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(0.50f, 0.50f, 0.85f)
        }
        pose[PoseLandmarkIndex.LEFT_HIP] = Landmark(0.52f, 0.56f, 0.90f)
        pose[PoseLandmarkIndex.RIGHT_HIP] = Landmark(0.48f, 0.56f, 0.90f)
        pose[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(0.52f, 0.35f, 0.90f)
        pose[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(0.48f, 0.53f, 0.90f)
        pose[PoseLandmarkIndex.NOSE] = Landmark(0.60f, 0.38f, 0.95f)

        val features = FeatureExtractor.extract(pose)
        assertNotNull(features)
        // Legacy f1 is inflated by foreshortening (~1.53), which caused the "always supine" bug.
        assertTrue(features!!.shoulderWidth > 1.0f)
        // New f15 perpendicular shoulder width stays narrow (< 0.50) so 2D fallback sees SIDE.
        assertTrue(features.perpShoulderWidth < PostureConfig.SUPINE_PERP_SHOULDER_WIDTH)

        val obs = pipeline.process(
            PoseFrame(1L, listOf(pose), 10, "CPU"),
            CameraConfig(bedQuad = bedQuad, reportLeftRight = false)
        )
        assertEquals(Posture.SIDE, obs.posture)
        assertEquals(Quality.OK, obs.quality)
    }

    @Test
    fun `3D Rules v1 classifies back left right accurately from both foot-of-bed and side views`() {
        val views = listOf(
            // Foot-of-bed view: spine points away from camera along -Z, chest faces +Y (up).
            Vec3(0f, 0f, -1f) to Vec3(1f, 0f, 0f),
            // Side-of-bed view: spine points along +X, chest faces +Y (up).
            Vec3(1f, 0f, 0f) to Vec3(0f, 0f, 1f)
        )

        for ((spineDir, leftDir) in views) {
            val supineWorld = buildWorldPose(spineDir, leftDir, rollDeg = 0f)
            val supineRef = TorsoOrientation.chestNormal(supineWorld)
            assertNotNull(supineRef)
            val cfg = CameraConfig(bedQuad = bedQuad, sideSign = 1, reportLeftRight = true, supineNormalRef = supineRef)
            val imagePose = validImagePose()

            // Feed 3 steady frames per posture so the default PostureStabilizer leaves "Settling".
            val backObs = processSteady3d(imagePose, supineWorld, cfg, startTimeMs = 1_000L)
            assertEquals(Posture.SUPINE, backObs.posture)
            assertEquals(Quality.OK, backObs.quality)
            assertNull(backObs.suggestedSide)

            // Left side (+90 deg) -> LEFT_SIDE
            val leftWorld = buildWorldPose(spineDir, leftDir, rollDeg = 90f)
            pipeline.onCalibrationChanged()
            val leftObs = processSteady3d(imagePose, leftWorld, cfg, startTimeMs = 5_000L)
            assertEquals(Posture.LEFT_SIDE, leftObs.posture)
            assertEquals(Posture.LEFT_SIDE, leftObs.suggestedSide)

            // Right side (-90 deg) -> RIGHT_SIDE
            val rightWorld = buildWorldPose(spineDir, leftDir, rollDeg = -90f)
            pipeline.onCalibrationChanged()
            val rightObs = processSteady3d(imagePose, rightWorld, cfg, startTimeMs = 10_000L)
            assertEquals(Posture.RIGHT_SIDE, rightObs.posture)
            assertEquals(Posture.RIGHT_SIDE, rightObs.suggestedSide)

            // With reportLeftRight = false (ModelPolicy default), outputs SIDE + suggestedSide.
            val sideOnlyCfg = cfg.copy(reportLeftRight = false)
            pipeline.onCalibrationChanged()
            val sideObs = processSteady3d(imagePose, leftWorld, sideOnlyCfg, startTimeMs = 15_000L)
            assertEquals(Posture.SIDE, sideObs.posture)
            assertEquals(Posture.LEFT_SIDE, sideObs.suggestedSide)
            pipeline.onCalibrationChanged()
        }
    }

    @Test
    fun `sideSign flips LEFT and RIGHT roll interpretation`() {
        val spine = Vec3(0f, 0f, -1f)
        val left = Vec3(1f, 0f, 0f)
        val supineRef = TorsoOrientation.chestNormal(buildWorldPose(spine, left, 0f))!!
        val leftWorld = buildWorldPose(spine, left, 85f)
        val imagePose = validImagePose()

        val normalObs = processSteady3d(
            imagePose,
            leftWorld,
            CameraConfig(bedQuad = bedQuad, sideSign = 1, reportLeftRight = true, supineNormalRef = supineRef),
            startTimeMs = 1_000L
        )
        pipeline.onCalibrationChanged()
        val flippedObs = processSteady3d(
            imagePose,
            leftWorld,
            CameraConfig(bedQuad = bedQuad, sideSign = -1, reportLeftRight = true, supineNormalRef = supineRef),
            startTimeMs = 5_000L
        )

        assertEquals(Posture.LEFT_SIDE, normalObs.posture)
        assertEquals(Posture.RIGHT_SIDE, flippedObs.posture)
    }

    @Test
    fun `3D boundary roll angles between 35 and 55 or above 125 classify as UNCLEAR`() {
        val spine = Vec3(0f, 0f, -1f)
        val left = Vec3(1f, 0f, 0f)
        val supineRef = TorsoOrientation.chestNormal(buildWorldPose(spine, left, 0f))!!
        val cfg = CameraConfig(bedQuad = bedQuad, sideSign = 1, reportLeftRight = true, supineNormalRef = supineRef)
        val imagePose = validImagePose()

        var t = 1_000L
        for (angle in listOf(40f, -45f, 130f, -150f, 179f)) {
            pipeline.onCalibrationChanged()
            val world = buildWorldPose(spine, left, rollDeg = angle)
            val obs = processSteady3d(imagePose, world, cfg, startTimeMs = t)
            assertEquals(Posture.UNCLEAR, obs.posture, "Expected UNCLEAR for roll=$angle deg")
            t += 5_000L
        }
    }

    @Test
    fun `missing or low-visibility world landmarks fall back cleanly to 2D rule`() {
        val imagePose = validImagePose(shoulderHalfWidth = 0.16f) // supine in 2D
        val spine = Vec3(0f, 0f, -1f)
        val left = Vec3(1f, 0f, 0f)
        val supineRef = TorsoOrientation.chestNormal(buildWorldPose(spine, left, 0f))!!
        val cfg = CameraConfig(bedQuad = bedQuad, supineNormalRef = supineRef)

        // Missing world landmarks -> hasRoll = false -> 2D fallback (un-stabilized) returns SUPINE.
        val fallbackPipeline = PosturePipeline(useStabilizer = false)
        val noWorldEval = fallbackPipeline.evaluate(PoseFrame(1L, listOf(imagePose), 10, "CPU"), cfg)
        assertFalse(noWorldEval.features!!.hasRoll)
        assertEquals(Posture.SUPINE, noWorldEval.observation.posture)

        // Low-visibility world landmarks (oriented 90 deg side) -> ignored -> 2D fallback returns SUPINE.
        val lowVisWorld = buildWorldPose(spine, left, rollDeg = 90f, visibility = 0.2f)
        val lowVisEval = fallbackPipeline.evaluate(PoseFrame(2L, listOf(imagePose), 10, "CPU", listOf(lowVisWorld)), cfg)
        assertFalse(lowVisEval.features!!.hasRoll)
        assertEquals(Posture.SUPINE, lowVisEval.observation.posture)
    }

    private fun processSteady3d(
        imagePose: List<Landmark>,
        worldPose: List<Landmark>,
        cfg: CameraConfig,
        startTimeMs: Long
    ) = (0..2).map { idx ->
        pipeline.process(PoseFrame(startTimeMs + idx * 1_000L, listOf(imagePose), 10, "CPU", listOf(worldPose)), cfg)
    }.last()

    @Test
    fun `LrModel and ModelPolicy refuse models with mismatched feature names or counts`() {
        val invalidFeaturesMeta = LrModelMeta(
            method = "LOSO",
            nSubjects = 5,
            nRows = 500,
            lrMacroF1 = 0.90f,
            rulesMacroF1 = 0.80f,
            lrBalancedAccLr = 0.90f,
            isValid = true,
            featureNames = listOf("f1", "f2", "f3")
        )
        val decision = ModelPolicy.evaluate(invalidFeaturesMeta)
        assertFalse(decision.allowLr)
        assertEquals("Model features don't match app", decision.reason)
    }

    private fun validImagePose(shoulderHalfWidth: Float = 0.16f): List<Landmark> {
        val lms = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(0.50f, 0.55f, 0.90f)
        }
        lms[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(0.50f + shoulderHalfWidth, 0.35f, 0.90f)
        lms[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(0.50f - shoulderHalfWidth, 0.35f, 0.90f)
        lms[PoseLandmarkIndex.LEFT_HIP] = Landmark(0.60f, 0.70f, 0.90f)
        lms[PoseLandmarkIndex.RIGHT_HIP] = Landmark(0.40f, 0.70f, 0.90f)
        lms[PoseLandmarkIndex.NOSE] = Landmark(0.50f, 0.25f, 0.95f)
        return lms
    }

    /** Builds a synthetic 3D world pose rotated by [rollDeg] around [spineDir]. */
    private fun buildWorldPose(
        spineDir: Vec3,
        baseLeftDir: Vec3,
        rollDeg: Float,
        visibility: Float = 0.95f
    ): List<Landmark> {
        val spine = spineDir.normalized()!!
        val left0 = (baseLeftDir - spine * baseLeftDir.dot(spine)).normalized()!!

        // Rotate left0 around spine by +rollDeg using Rodrigues' rotation formula.
        val rad = Math.toRadians(rollDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val leftRot = left0 * c + spine.cross(left0) * s

        val shoulderHalf = 0.20f
        val hipHalf = 0.14f
        val midShoulders = spine * 0.25f
        val midHips = spine * -0.25f

        val ls = midShoulders + leftRot * shoulderHalf
        val rs = midShoulders - leftRot * shoulderHalf
        val lh = midHips + leftRot * hipHalf
        val rh = midHips - leftRot * hipHalf

        val lms = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(0f, 0f, visibility, 0f)
        }
        lms[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(ls.x, ls.y, visibility, ls.z)
        lms[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(rs.x, rs.y, visibility, rs.z)
        lms[PoseLandmarkIndex.LEFT_HIP] = Landmark(lh.x, lh.y, visibility, lh.z)
        lms[PoseLandmarkIndex.RIGHT_HIP] = Landmark(rh.x, rh.y, visibility, rh.z)
        return lms
    }
}
