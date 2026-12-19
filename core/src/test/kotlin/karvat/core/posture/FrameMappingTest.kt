package karvat.core.posture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FrameMappingTest {

    @Test
    fun `fittedImageRect letterboxes tall view and pillarboxes wide view`() {
        // 3:4 portrait frame (480x640 -> aspect 0.75) inside tall 9:20 view (900x2000).
        val tallFitted = FrameMapping.fittedImageRect(
            viewWidth = 900f,
            viewHeight = 2000f,
            frameWidth = 480,
            frameHeight = 640
        )
        assertEquals(0f, tallFitted.left, 1e-4f)
        assertEquals(900f, tallFitted.right, 1e-4f)
        assertEquals(1200f, tallFitted.height, 1e-2f)
        assertEquals(400f, tallFitted.top, 1e-2f)
        assertEquals(1600f, tallFitted.bottom, 1e-2f)

        // 3:4 portrait frame inside wide tablet/landscape view (2000x1000).
        val wideFitted = FrameMapping.fittedImageRect(
            viewWidth = 2000f,
            viewHeight = 1000f,
            frameWidth = 480,
            frameHeight = 640
        )
        assertEquals(0f, wideFitted.top, 1e-4f)
        assertEquals(1000f, wideFitted.bottom, 1e-4f)
        assertEquals(750f, wideFitted.width, 1e-2f)
        assertEquals(625f, wideFitted.left, 1e-2f)
        assertEquals(1375f, wideFitted.right, 1e-2f)
    }

    @Test
    fun `analysisToScreen and screenToAnalysis round-trip across 0 90 180 270 rotations`() {
        val fitted = FrameMapping.fittedImageRect(1080f, 2400f, 480, 640)
        val ax = 0.25f
        val ay = 0.70f

        for (rot in listOf(0, 90, 180, 270)) {
            val screen = FrameMapping.analysisToScreen(ax, ay, rot, fitted)
            val back = FrameMapping.screenToAnalysis(screen.x, screen.y, rot, fitted)
            assertEquals(ax, back.x, 1e-4f, "X mismatch at rotation $rot")
            assertEquals(ay, back.y, 1e-4f, "Y mismatch at rotation $rot")
        }
    }

    @Test
    fun `bedRoiToScreenRect and screenRectToBedRoi round-trip across all rotations and letterboxing`() {
        val roi = BedRoi(left = 0.15f, top = 0.20f, right = 0.80f, bottom = 0.90f)
        val rects = listOf(
            FrameMapping.fittedImageRect(900f, 2000f, 480, 640),  // tall letterboxed
            FrameMapping.fittedImageRect(2000f, 1000f, 480, 640)  // wide pillarboxed
        )

        for (fitted in rects) {
            for (rot in listOf(0, 90, 180, 270)) {
                val screenRect = FrameMapping.bedRoiToScreenRect(roi, rot, fitted)
                val backRoi = FrameMapping.screenRectToBedRoi(screenRect, rot, fitted)
                assertEquals(roi.left, backRoi.left, 1e-4f)
                assertEquals(roi.top, backRoi.top, 1e-4f)
                assertEquals(roi.right, backRoi.right, 1e-4f)
                assertEquals(roi.bottom, backRoi.bottom, 1e-4f)
            }
        }
    }
}
