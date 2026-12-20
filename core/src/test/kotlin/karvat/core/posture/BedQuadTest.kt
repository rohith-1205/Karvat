package karvat.core.posture

import karvat.core.model.Landmark
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class BedQuadTest {

    private val rect = BedQuad.fromRect(BedRoi(left = 0.2f, top = 0.1f, right = 0.8f, bottom = 0.9f))

    // Typical perspective trapezoid: far end narrower at the top, near end wider at the bottom.
    private val trapezoid = BedQuad(
        topLeft = Point2D(0.30f, 0.15f),
        topRight = Point2D(0.70f, 0.15f),
        bottomRight = Point2D(0.90f, 0.85f),
        bottomLeft = Point2D(0.10f, 0.85f)
    )

    // Tilted diamond-like convex quad.
    private val tilted = BedQuad(
        topLeft = Point2D(0.45f, 0.10f),
        topRight = Point2D(0.85f, 0.40f),
        bottomRight = Point2D(0.55f, 0.90f),
        bottomLeft = Point2D(0.15f, 0.60f)
    )

    @Test
    fun `contains checks inside outside and edge for rectangle trapezoid and tilted quads`() {
        // Rectangle
        assertTrue(rect.contains(0.5f, 0.5f))
        assertTrue(rect.contains(0.2f, 0.5f)) // edge
        assertTrue(rect.contains(0.8f, 0.9f)) // corner
        assertFalse(rect.contains(0.19f, 0.5f))
        assertFalse(rect.contains(0.5f, 0.91f))

        // Trapezoid (narrower at top: x in [0.30..0.70] at y=0.15)
        assertTrue(trapezoid.contains(0.50f, 0.50f))
        assertTrue(trapezoid.contains(0.30f, 0.15f)) // corner
        assertTrue(trapezoid.contains(0.20f, 0.50f)) // midpoint of left slanted edge
        assertFalse(trapezoid.contains(0.15f, 0.20f)) // inside bounding rect, outside trapezoid!
        assertFalse(trapezoid.contains(0.85f, 0.20f)) // inside bounding rect, outside trapezoid!

        // Tilted quad
        assertTrue(tilted.contains(0.50f, 0.50f))
        assertTrue(tilted.contains(0.45f, 0.10f)) // top corner
        assertFalse(tilted.contains(0.20f, 0.20f)) // outside top-left
        assertFalse(tilted.contains(0.80f, 0.80f)) // outside bottom-right
    }

    @Test
    fun `isValid rejects non-convex self-intersecting tiny area short edge and out-of-bounds quads`() {
        assertTrue(rect.isValid())
        assertTrue(trapezoid.isValid())
        assertTrue(tilted.isValid())

        // Non-convex (arrowhead / concave)
        val concave = BedQuad(
            topLeft = Point2D(0.1f, 0.1f),
            topRight = Point2D(0.9f, 0.1f),
            bottomRight = Point2D(0.9f, 0.9f),
            bottomLeft = Point2D(0.6f, 0.3f)
        )
        assertFalse(concave.isConvex())
        assertFalse(concave.isValid())

        // Self-intersecting bowtie (bottom corners swapped)
        val bowtie = BedQuad(
            topLeft = Point2D(0.1f, 0.1f),
            topRight = Point2D(0.9f, 0.1f),
            bottomRight = Point2D(0.1f, 0.9f),
            bottomLeft = Point2D(0.9f, 0.9f)
        )
        assertTrue(bowtie.isSelfIntersecting())
        assertFalse(bowtie.isValid())

        // Too small area (0.10 x 0.10 = 0.01 < 0.05)
        val tinyArea = BedQuad.fromRect(BedRoi(0.4f, 0.4f, 0.5f, 0.5f))
        assertFalse(tinyArea.isValid())

        // One edge shorter than 5% (top edge = 0.03 < 0.05), even though area >= 0.05
        val shortEdge = BedQuad(
            topLeft = Point2D(0.485f, 0.05f),
            topRight = Point2D(0.515f, 0.05f),
            bottomRight = Point2D(0.95f, 0.95f),
            bottomLeft = Point2D(0.05f, 0.95f)
        )
        assertTrue(shortEdge.area() > PostureConfig.MIN_BED_QUAD_AREA)
        assertFalse(shortEdge.isValid())

        // Point outside [0..1]
        val outOfBounds = BedQuad(
            topLeft = Point2D(-0.05f, 0.1f),
            topRight = Point2D(0.8f, 0.1f),
            bottomRight = Point2D(0.8f, 0.9f),
            bottomLeft = Point2D(0.2f, 0.9f)
        )
        assertFalse(outOfBounds.isValid())
    }

    @Test
    fun `longAxis averages the longer pair of edges for vertical and horizontal trapezoids`() {
        // Vertical trapezoid: mean side ≈ 0.728, mean end = (0.4 + 0.8) / 2 = 0.60 -> vertical axis (0, 1).
        val vAxis = trapezoid.longAxis()
        assertEquals(0f, vAxis.x, 1e-4f)
        assertEquals(1f, vAxis.y, 1e-4f)

        // Horizontal trapezoid: far end on right is shorter, ends (top/bottom) are longer.
        val horizTrap = BedQuad(
            topLeft = Point2D(0.10f, 0.20f),
            topRight = Point2D(0.90f, 0.30f),
            bottomRight = Point2D(0.90f, 0.70f),
            bottomLeft = Point2D(0.10f, 0.80f)
        )
        val hAxis = horizTrap.longAxis()
        assertEquals(1f, hAxis.x, 1e-4f)
        assertEquals(0f, hAxis.y, 1e-4f)
    }

    @Test
    fun `PersonPicker selects patient inside trapezoid and ignores caregiver outside slanted edge`() {
        // Patient lying vertically inside the trapezoid bed.
        val patient = poseWithCore(
            ls = Landmark(0.42f, 0.35f, 0.75f),
            rs = Landmark(0.58f, 0.35f, 0.75f),
            lh = Landmark(0.42f, 0.65f, 0.75f),
            rh = Landmark(0.58f, 0.65f, 0.75f)
        )
        // Caregiver standing beside the narrower far end — inside the bounding box [0.10..0.90],
        // but outside the trapezoid's slanted left edge!
        val caregiver = poseWithCore(
            ls = Landmark(0.12f, 0.20f, 0.99f),
            rs = Landmark(0.20f, 0.20f, 0.99f),
            lh = Landmark(0.12f, 0.42f, 0.99f),
            rh = Landmark(0.20f, 0.42f, 0.99f)
        )

        assertEquals(0f, PersonPicker.coreJointsInsideRoiFraction(caregiver, trapezoid), 1e-5f)
        assertEquals(1f, PersonPicker.coreJointsInsideRoiFraction(patient, trapezoid), 1e-5f)
        assertEquals(1, PersonPicker.pickIndex(listOf(caregiver, patient), trapezoid))
    }

    @Test
    fun `drag math moves each corner independently blocks invalid moves and clamps whole shape`() {
        val fitted = FittedRect(left = 100f, top = 200f, right = 1100f, bottom = 1200f)

        // Grab top-left (0.2, 0.1 -> 300, 300) slightly off-center (315, 310) -> no jump.
        val grabTl = BedQuadDragMath.beginGrab(rect, 315f, 310f, fitted, touchRadiusPx = 40f)!!
        assertEquals(BedQuadDragTarget.TOP_LEFT, grabTl.target)

        val stationary = BedQuadDragMath.updateDrag(grabTl, rect, 315f, 310f, fitted)
        assertFalse(stationary.blocked)
        assertTrue(rect.approxEquals(stationary.quad))

        // Drag only TL inward to (0.35, 0.15) -> TR/BR/BL stay untouched.
        val moved = BedQuadDragMath.updateDrag(grabTl, rect, 465f, 360f, fitted)
        assertFalse(moved.blocked)
        assertEquals(0.35f, moved.quad.topLeft.x, 1e-4f)
        assertEquals(0.15f, moved.quad.topLeft.y, 1e-4f)
        assertEquals(rect.topRight, moved.quad.topRight)
        assertEquals(rect.bottomRight, moved.quad.bottomRight)
        assertEquals(rect.bottomLeft, moved.quad.bottomLeft)

        // Attempt to drag TL past the diagonal (making the quad concave/flipped) -> blocked at last valid!
        val invalid = BedQuadDragMath.updateDrag(grabTl, moved.quad, 965f, 960f, fitted)
        assertTrue(invalid.blocked)
        assertTrue(moved.quad.approxEquals(invalid.quad))

        // Drag inside moves whole shape while preserving dimensions and clamping to [0..1].
        val grabInside = BedQuadDragMath.beginGrab(trapezoid, 600f, 700f, fitted, touchRadiusPx = 40f)!!
        assertEquals(BedQuadDragTarget.INSIDE, grabInside.target)
        val shifted = BedQuadDragMath.updateDrag(grabInside, trapezoid, 2000f, -500f, fitted)
        assertFalse(shifted.blocked)
        assertEquals(1f, shifted.quad.bottomRight.x, 1e-5f)
        assertEquals(0f, shifted.quad.topLeft.y, 1e-5f)
        assertEquals(trapezoid.area(), shifted.quad.area(), 1e-4f)
    }

    @Test
    fun `BedQuad round-trips through FrameMapping across all rotations and letterboxing`() {
        val fittedRects = listOf(
            FrameMapping.fittedImageRect(1080f, 2400f, 480, 640),
            FrameMapping.fittedImageRect(2400f, 1080f, 640, 480)
        )
        for (fitted in fittedRects) {
            for (rot in listOf(0, 90, 180, 270)) {
                val screenQuad = FrameMapping.bedQuadToScreenQuad(trapezoid, rot, fitted)
                val back = FrameMapping.screenQuadToBedQuad(screenQuad, rot, fitted)
                assertTrue(
                    trapezoid.approxEquals(back, eps = 1e-3f),
                    "quad round-trip mismatch rot=$rot fitted=$fitted: $trapezoid vs $back"
                )
                assertTrue(abs(trapezoid.area() - back.area()) < 1e-3f)
            }
        }
    }

    private fun poseWithCore(
        ls: Landmark,
        rs: Landmark,
        lh: Landmark,
        rh: Landmark
    ): List<Landmark> {
        val list = MutableList(PoseLandmarkIndex.TOTAL_LANDMARKS) { Landmark(0.5f, 0.5f, 0.8f) }
        list[PoseLandmarkIndex.LEFT_SHOULDER] = ls
        list[PoseLandmarkIndex.RIGHT_SHOULDER] = rs
        list[PoseLandmarkIndex.LEFT_HIP] = lh
        list[PoseLandmarkIndex.RIGHT_HIP] = rh
        return list
    }
}
