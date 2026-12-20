package karvat.core.posture

/** 2D point in either normalized [0..1] or screen-pixel coordinates. */
data class Point2D(val x: Float, val y: Float)

/** Axis-aligned rectangle on screen (or normalized space) matching FIT_CENTER image bounds. */
data class FittedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * Pure coordinate mapper converting between MediaPipe analysis-frame coordinates (which include
 * `extraRotationDegrees`) and the letterboxed/pillarboxed FIT_CENTER PreviewView rectangle on screen.
 */
object FrameMapping {

    fun normalizeRotationDegrees(degrees: Int): Int = ((degrees % 360) + 360) % 360

    /**
     * Computes the exact rectangle inside ([viewWidth], [viewHeight]) occupied by a FIT_CENTER
     * preview whose upright frame dimensions are ([frameWidth], [frameHeight]).
     */
    fun fittedImageRect(
        viewWidth: Float,
        viewHeight: Float,
        frameWidth: Int,
        frameHeight: Int
    ): FittedRect {
        if (viewWidth <= 0f || viewHeight <= 0f || frameWidth <= 0 || frameHeight <= 0) {
            return FittedRect(0f, 0f, viewWidth.coerceAtLeast(0f), viewHeight.coerceAtLeast(0f))
        }
        val viewAspect = viewWidth / viewHeight
        val frameAspect = frameWidth.toFloat() / frameHeight.toFloat()
        return if (viewAspect > frameAspect) {
            // Wide view: image fills full height, pillarboxed symmetrically on left/right.
            val fittedW = viewHeight * frameAspect
            val offsetX = (viewWidth - fittedW) / 2f
            FittedRect(offsetX, 0f, offsetX + fittedW, viewHeight)
        } else {
            // Tall view: image fills full width, letterboxed symmetrically on top/bottom.
            val fittedH = viewWidth / frameAspect
            val offsetY = (viewHeight - fittedH) / 2f
            FittedRect(0f, offsetY, viewWidth, offsetY + fittedH)
        }
    }

    /** Inverse of CameraController's clockwise rotation: analysis-frame [0..1] -> preview [0..1]. */
    fun unrotatePoint(x: Float, y: Float, extraRotationDegrees: Int): Point2D =
        when (normalizeRotationDegrees(extraRotationDegrees)) {
            90 -> Point2D(y, 1f - x)
            180 -> Point2D(1f - x, 1f - y)
            270 -> Point2D(1f - y, x)
            else -> Point2D(x, y)
        }

    /** Forward clockwise rotation matching CameraController: preview [0..1] -> analysis-frame [0..1]. */
    fun rotatePoint(x: Float, y: Float, extraRotationDegrees: Int): Point2D =
        when (normalizeRotationDegrees(extraRotationDegrees)) {
            90 -> Point2D(1f - y, x)
            180 -> Point2D(1f - x, 1f - y)
            270 -> Point2D(y, 1f - x)
            else -> Point2D(x, y)
        }

    /** Maps an analysis-frame normalized coordinate ([x], [y]) into screen coordinates in [fittedRect]. */
    fun analysisToScreen(
        x: Float,
        y: Float,
        extraRotationDegrees: Int,
        fittedRect: FittedRect
    ): Point2D {
        val preview = unrotatePoint(x, y, extraRotationDegrees)
        return Point2D(
            x = fittedRect.left + preview.x * fittedRect.width,
            y = fittedRect.top + preview.y * fittedRect.height
        )
    }

    /** Maps a screen coordinate ([screenX], [screenY]) back into analysis-frame [0..1] coordinates. */
    fun screenToAnalysis(
        screenX: Float,
        screenY: Float,
        extraRotationDegrees: Int,
        fittedRect: FittedRect
    ): Point2D {
        val w = fittedRect.width.coerceAtLeast(1e-6f)
        val h = fittedRect.height.coerceAtLeast(1e-6f)
        val previewX = ((screenX - fittedRect.left) / w).coerceIn(0f, 1f)
        val previewY = ((screenY - fittedRect.top) / h).coerceIn(0f, 1f)
        return rotatePoint(previewX, previewY, extraRotationDegrees)
    }

    /** Maps a [BedRoi] in analysis coordinates into a screen-space rectangle inside [fittedRect]. */
    fun bedRoiToScreenRect(
        bedRoi: BedRoi,
        extraRotationDegrees: Int,
        fittedRect: FittedRect
    ): FittedRect {
        val p1 = analysisToScreen(bedRoi.left, bedRoi.top, extraRotationDegrees, fittedRect)
        val p2 = analysisToScreen(bedRoi.right, bedRoi.bottom, extraRotationDegrees, fittedRect)
        return FittedRect(
            left = minOf(p1.x, p2.x),
            top = minOf(p1.y, p2.y),
            right = maxOf(p1.x, p2.x),
            bottom = maxOf(p1.y, p2.y)
        )
    }

    /** Maps a screen-space rectangle inside [fittedRect] into a clamped analysis-frame [BedRoi]. */
    fun screenRectToBedRoi(
        screenRect: FittedRect,
        extraRotationDegrees: Int,
        fittedRect: FittedRect
    ): BedRoi {
        val p1 = screenToAnalysis(screenRect.left, screenRect.top, extraRotationDegrees, fittedRect)
        val p2 = screenToAnalysis(screenRect.right, screenRect.bottom, extraRotationDegrees, fittedRect)
        return BedRoi(
            left = minOf(p1.x, p2.x).coerceIn(0f, 1f),
            top = minOf(p1.y, p2.y).coerceIn(0f, 1f),
            right = maxOf(p1.x, p2.x).coerceIn(0f, 1f),
            bottom = maxOf(p1.y, p2.y).coerceIn(0f, 1f)
        )
    }

    /** Maps a [BedQuad] in analysis coordinates into preview-normalized [0..1] coordinates. */
    fun bedQuadToPreviewQuad(bedQuad: BedQuad, extraRotationDegrees: Int): BedQuad = BedQuad(
        topLeft = unrotatePoint(bedQuad.topLeft.x, bedQuad.topLeft.y, extraRotationDegrees),
        topRight = unrotatePoint(bedQuad.topRight.x, bedQuad.topRight.y, extraRotationDegrees),
        bottomRight = unrotatePoint(bedQuad.bottomRight.x, bedQuad.bottomRight.y, extraRotationDegrees),
        bottomLeft = unrotatePoint(bedQuad.bottomLeft.x, bedQuad.bottomLeft.y, extraRotationDegrees)
    )

    /** Maps a preview-normalized [0..1] [BedQuad] into analysis-frame coordinates. */
    fun previewQuadToBedQuad(previewQuad: BedQuad, extraRotationDegrees: Int): BedQuad = BedQuad(
        topLeft = rotatePoint(previewQuad.topLeft.x, previewQuad.topLeft.y, extraRotationDegrees),
        topRight = rotatePoint(previewQuad.topRight.x, previewQuad.topRight.y, extraRotationDegrees),
        bottomRight = rotatePoint(previewQuad.bottomRight.x, previewQuad.bottomRight.y, extraRotationDegrees),
        bottomLeft = rotatePoint(previewQuad.bottomLeft.x, previewQuad.bottomLeft.y, extraRotationDegrees)
    )

    /** Maps a [BedQuad] in analysis coordinates into screen-space corners inside [fittedRect]. */
    fun bedQuadToScreenQuad(
        bedQuad: BedQuad,
        extraRotationDegrees: Int,
        fittedRect: FittedRect
    ): BedQuad = BedQuad(
        topLeft = analysisToScreen(bedQuad.topLeft.x, bedQuad.topLeft.y, extraRotationDegrees, fittedRect),
        topRight = analysisToScreen(bedQuad.topRight.x, bedQuad.topRight.y, extraRotationDegrees, fittedRect),
        bottomRight = analysisToScreen(bedQuad.bottomRight.x, bedQuad.bottomRight.y, extraRotationDegrees, fittedRect),
        bottomLeft = analysisToScreen(bedQuad.bottomLeft.x, bedQuad.bottomLeft.y, extraRotationDegrees, fittedRect)
    )

    /** Maps screen-space corners inside [fittedRect] back into a clamped analysis-frame [BedQuad]. */
    fun screenQuadToBedQuad(
        screenQuad: BedQuad,
        extraRotationDegrees: Int,
        fittedRect: FittedRect
    ): BedQuad = BedQuad(
        topLeft = screenToAnalysis(screenQuad.topLeft.x, screenQuad.topLeft.y, extraRotationDegrees, fittedRect),
        topRight = screenToAnalysis(screenQuad.topRight.x, screenQuad.topRight.y, extraRotationDegrees, fittedRect),
        bottomRight = screenToAnalysis(screenQuad.bottomRight.x, screenQuad.bottomRight.y, extraRotationDegrees, fittedRect),
        bottomLeft = screenToAnalysis(screenQuad.bottomLeft.x, screenQuad.bottomLeft.y, extraRotationDegrees, fittedRect)
    )
}
