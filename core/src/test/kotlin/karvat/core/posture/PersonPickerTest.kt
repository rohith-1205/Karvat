package karvat.core.posture

import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.Quality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PersonPickerTest {

    private val bedQuad = BedQuad.fromRect(BedRoi(left = 0.15f, top = 0.25f, right = 0.85f, bottom = 0.75f))

    @Test
    fun `caregiver standing beside bed overlapping ROI with higher visibility is rejected and patient is chosen`() {
        // Patient lying horizontally along the bed's long axis (all 4 core joints inside ROI).
        val patientImg = poseWithCore(
            ls = Landmark(0.35f, 0.45f, 0.80f),
            rs = Landmark(0.35f, 0.55f, 0.80f),
            lh = Landmark(0.65f, 0.45f, 0.80f),
            rh = Landmark(0.65f, 0.55f, 0.80f)
        )
        val patientWorld = worldPoseWithSpine(Vec3(0f, 0f, -1f), visibility = 0.80f)

        // Caregiver standing upright beside the bed (overlapping ROI, higher visibility 0.99).
        val caregiverImg = poseWithCore(
            ls = Landmark(0.22f, 0.28f, 0.99f),
            rs = Landmark(0.32f, 0.28f, 0.99f),
            lh = Landmark(0.22f, 0.65f, 0.99f),
            rh = Landmark(0.32f, 0.65f, 0.99f)
        )
        val caregiverWorld = worldPoseWithSpine(Vec3(0f, -1f, 0f), visibility = 0.99f)

        val pickedIdx = PersonPicker.pickIndex(
            poses = listOf(caregiverImg, patientImg),
            bedQuad = bedQuad,
            worldPoses = listOf(caregiverWorld, patientWorld)
        )
        assertEquals(1, pickedIdx)
    }

    @Test
    fun `only caregiver detected returns NO_PERSON and never falls back to caregiver`() {
        val pipeline = PosturePipeline()

        // Case 1: Caregiver upright in 3D world landmarks inside ROI.
        val uprightImg = poseWithCore(
            ls = Landmark(0.45f, 0.35f, 0.95f),
            rs = Landmark(0.55f, 0.35f, 0.95f),
            lh = Landmark(0.45f, 0.65f, 0.95f),
            rh = Landmark(0.55f, 0.65f, 0.95f)
        )
        val uprightWorld = worldPoseWithSpine(Vec3(0f, -1f, 0f), visibility = 0.95f)
        val obs1 = pipeline.process(
            PoseFrame(1L, listOf(uprightImg), 10, "CPU", listOf(uprightWorld)),
            CameraConfig(bedQuad = bedQuad)
        )
        assertEquals(Posture.NO_PERSON, obs1.posture)
        assertEquals(Quality.NO_PERSON, obs1.quality)

        // Case 2: Caregiver leaning in with only 2 of 4 core joints inside ROI (50% < 75%).
        val halfInImg = poseWithCore(
            ls = Landmark(0.30f, 0.15f, 0.95f), // outside top
            rs = Landmark(0.40f, 0.15f, 0.95f), // outside top
            lh = Landmark(0.30f, 0.40f, 0.95f), // inside
            rh = Landmark(0.40f, 0.40f, 0.95f)  // inside
        )
        assertNull(PersonPicker.pickIndex(listOf(halfInImg), bedQuad))
    }

    @Test
    fun `patient stays tracked via continuity when a second higher-visibility person moves inside ROI`() {
        val patient = poseWithCore(
            ls = Landmark(0.30f, 0.42f, 0.72f),
            rs = Landmark(0.30f, 0.52f, 0.72f),
            lh = Landmark(0.52f, 0.42f, 0.72f),
            rh = Landmark(0.52f, 0.52f, 0.72f)
        )
        val lastHipMid = PersonPicker.hipMidpoint(patient)

        val movingSecondPerson = poseWithCore(
            ls = Landmark(0.55f, 0.35f, 0.99f),
            rs = Landmark(0.55f, 0.45f, 0.99f),
            lh = Landmark(0.78f, 0.35f, 0.99f),
            rh = Landmark(0.78f, 0.45f, 0.99f)
        )

        val pickedIdx = PersonPicker.pickIndex(
            poses = listOf(movingSecondPerson, patient),
            bedQuad = bedQuad,
            lastPatientHipMid = lastHipMid
        )
        assertEquals(1, pickedIdx)
    }

    private fun poseWithCore(
        ls: Landmark,
        rs: Landmark,
        lh: Landmark,
        rh: Landmark
    ): List<Landmark> {
        val list = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(0.5f, 0.5f, 0.8f)
        }
        list[PoseLandmarkIndex.LEFT_SHOULDER] = ls
        list[PoseLandmarkIndex.RIGHT_SHOULDER] = rs
        list[PoseLandmarkIndex.LEFT_HIP] = lh
        list[PoseLandmarkIndex.RIGHT_HIP] = rh
        return list
    }

    private fun worldPoseWithSpine(spineDir: Vec3, visibility: Float): List<Landmark> {
        val spine = spineDir.normalized()!!
        val ms = spine * 0.25f
        val mh = spine * -0.25f
        val list = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) {
            Landmark(0f, 0f, visibility, 0f)
        }
        list[PoseLandmarkIndex.LEFT_SHOULDER] = Landmark(ms.x + 0.1f, ms.y, visibility, ms.z)
        list[PoseLandmarkIndex.RIGHT_SHOULDER] = Landmark(ms.x - 0.1f, ms.y, visibility, ms.z)
        list[PoseLandmarkIndex.LEFT_HIP] = Landmark(mh.x + 0.1f, mh.y, visibility, mh.z)
        list[PoseLandmarkIndex.RIGHT_HIP] = Landmark(mh.x - 0.1f, mh.y, visibility, mh.z)
        return list
    }
}
