package karvat.core.posture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BedRoiDragTest {

    private val fitted = FittedRect(left = 100f, top = 200f, right = 1100f, bottom = 1200f)

    @Test
    fun `normalizeAndClamp flips crossed corners and clamps outside image bounds`() {
        val crossed = BedRoiDragMath.normalizeAndClamp(x1 = 0.8f, y1 = 0.9f, x2 = 0.2f, y2 = 0.1f)
        assertEquals(0.2f, crossed.left, 1e-5f)
        assertEquals(0.1f, crossed.top, 1e-5f)
        assertEquals(0.8f, crossed.right, 1e-5f)
        assertEquals(0.9f, crossed.bottom, 1e-5f)

        val clamped = BedRoiDragMath.normalizeAndClamp(x1 = -0.3f, y1 = -0.5f, x2 = 1.4f, y2 = 1.2f)
        assertEquals(0f, clamped.left, 1e-5f)
        assertEquals(0f, clamped.top, 1e-5f)
        assertEquals(1f, clamped.right, 1e-5f)
        assertEquals(1f, clamped.bottom, 1e-5f)
    }

    @Test
    fun `normalizeAndClamp enforces minimum 15 percent size inside bounds`() {
        val tinyCenter = BedRoiDragMath.normalizeAndClamp(0.50f, 0.50f, 0.52f, 0.51f)
        assertTrue(tinyCenter.width >= 0.15f - 1e-5f)
        assertTrue(tinyCenter.height >= 0.15f - 1e-5f)
        assertEquals(0.51f, (tinyCenter.left + tinyCenter.right) / 2f, 1e-4f)

        val tinyCorner = BedRoiDragMath.normalizeAndClamp(0.98f, 0.99f, 1.0f, 1.0f)
        assertEquals(0.85f, tinyCorner.left, 1e-5f)
        assertEquals(1.0f, tinyCorner.right, 1e-5f)
        assertEquals(0.85f, tinyCorner.top, 1e-5f)
        assertEquals(1.0f, tinyCorner.bottom, 1e-5f)
    }

    @Test
    fun `beginGrab and updateDrag do not jump when grabbed off-centre and allow corners to cross`() {
        val startBox = NormalizedBox(0.20f, 0.20f, 0.80f, 0.80f)
        // Top-left corner is at (300, 400). Grab 20 px right and 15 px down from exact corner.
        val grab = BedRoiDragMath.beginGrab(
            box = startBox,
            pointerX = 320f,
            pointerY = 415f,
            fitted = fitted,
            touchRadiusPx = 40f
        )
        assertNotNull(grab)
        assertEquals(BedBoxDragTarget.TOP_LEFT, grab!!.target)

        // With zero finger movement, the box must stay EXACTLY where it was (no jump).
        val stationary = BedRoiDragMath.updateDrag(grab, 320f, 415f, fitted)
        assertEquals(startBox.left, stationary.left, 1e-5f)
        assertEquals(startBox.top, stationary.top, 1e-5f)
        assertEquals(startBox.right, stationary.right, 1e-5f)
        assertEquals(startBox.bottom, stationary.bottom, 1e-5f)

        // Drag the top-left corner past the bottom-right corner (900, 1000) to (1100, 1200) -> corners cross & normalize!
        // Note: offset is (-20, -15), so pointer (1120, 1215) places the dragged corner at (1100, 1200) = (1.0, 1.0).
        val crossed = BedRoiDragMath.updateDrag(grab, 1120f, 1215f, fitted)
        assertEquals(0.80f, crossed.left, 1e-5f)
        assertEquals(0.80f, crossed.top, 1e-5f)
        assertEquals(1.00f, crossed.right, 1e-5f)
        assertEquals(1.00f, crossed.bottom, 1e-5f)
    }

    @Test
    fun `dragging inside box preserves size and clamps cleanly to edges`() {
        val startBox = NormalizedBox(0.20f, 0.30f, 0.60f, 0.80f)
        val grab = BedRoiDragMath.beginGrab(
            box = startBox,
            pointerX = 500f,
            pointerY = 700f,
            fitted = fitted,
            touchRadiusPx = 40f
        )
        assertNotNull(grab)
        assertEquals(BedBoxDragTarget.INSIDE, grab!!.target)

        val moved = BedRoiDragMath.updateDrag(grab, 1500f, -200f, fitted)
        assertEquals(0.60f, moved.left, 1e-5f)
        assertEquals(1.00f, moved.right, 1e-5f)
        assertEquals(0.00f, moved.top, 1e-5f)
        assertEquals(0.50f, moved.bottom, 1e-5f)
    }

    @Test
    fun `saved BedRoi round-trips through FrameMapping across all rotations`() {
        val savedBox = NormalizedBox(0.18f, 0.22f, 0.77f, 0.89f)
        val fittedRects = listOf(
            FrameMapping.fittedImageRect(1080f, 2400f, 480, 640),
            FrameMapping.fittedImageRect(2400f, 1080f, 640, 480)
        )
        for (fr in fittedRects) {
            for (rot in listOf(0, 90, 180, 270)) {
                val screenRect = FittedRect(
                    left = fr.left + savedBox.left * fr.width,
                    top = fr.top + savedBox.top * fr.height,
                    right = fr.left + savedBox.right * fr.width,
                    bottom = fr.top + savedBox.bottom * fr.height
                )
                val analysisRoi = FrameMapping.screenRectToBedRoi(screenRect, rot, fr)
                val reopened = FrameMapping.bedRoiToScreenRect(analysisRoi, rot, fr)
                assertEquals(screenRect.left, reopened.left, 1e-2f, "left mismatch rot=$rot")
                assertEquals(screenRect.top, reopened.top, 1e-2f, "top mismatch rot=$rot")
                assertEquals(screenRect.right, reopened.right, 1e-2f, "right mismatch rot=$rot")
                assertEquals(screenRect.bottom, reopened.bottom, 1e-2f, "bottom mismatch rot=$rot")
            }
        }
    }
}
