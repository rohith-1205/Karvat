package karvat.core.posture

import kotlin.math.hypot

/** Normalized [0..1] rectangle in fitted preview-image coordinates. */
data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** Which part of the bed ROI box the user grabbed. */
enum class BedBoxDragTarget {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    INSIDE
}

/** Immutable snapshot captured at pointer-down so drags never jump or accumulate rounding drift. */
data class BedBoxGrab(
    val target: BedBoxDragTarget,
    /** Opposite corner in normalized [0..1] preview coordinates when dragging a corner. */
    val anchorX: Float,
    val anchorY: Float,
    /** Pixel delta from the finger to the grabbed corner (or top-left for INSIDE drags). */
    val grabOffsetX: Float,
    val grabOffsetY: Float,
    /** Box dimensions preserved when dragging inside the box. */
    val boxWidth: Float,
    val boxHeight: Float
)

/**
 * Pure Kotlin hit-testing, normalization, clamping, and drag math for the calibration bed ROI.
 * Corners are free to cross each other; every result is normalized, clamped to [0..1], and
 * guaranteed to be at least [PostureConfig.MIN_BED_ROI_SIZE] in both width and height.
 */
object BedRoiDragMath {

    /**
     * Hit-tests the four corners within [touchRadiusPx] (picking the nearest corner first),
     * falling back to [BedBoxDragTarget.INSIDE] when the pointer lies inside the box.
     */
    fun beginGrab(
        box: NormalizedBox,
        pointerX: Float,
        pointerY: Float,
        fitted: FittedRect,
        touchRadiusPx: Float
    ): BedBoxGrab? {
        val leftPx = fitted.left + box.left * fitted.width
        val topPx = fitted.top + box.top * fitted.height
        val rightPx = fitted.left + box.right * fitted.width
        val bottomPx = fitted.top + box.bottom * fitted.height

        val corners = listOf(
            BedBoxDragTarget.TOP_LEFT to Point2D(leftPx, topPx),
            BedBoxDragTarget.TOP_RIGHT to Point2D(rightPx, topPx),
            BedBoxDragTarget.BOTTOM_LEFT to Point2D(leftPx, bottomPx),
            BedBoxDragTarget.BOTTOM_RIGHT to Point2D(rightPx, bottomPx)
        )

        val nearest = corners
            .map { (target, pos) -> Triple(target, pos, hypot(pointerX - pos.x, pointerY - pos.y)) }
            .minByOrNull { it.third }

        if (nearest != null && nearest.third <= touchRadiusPx) {
            val (target, cornerPos, _) = nearest
            val (anchorX, anchorY) = when (target) {
                BedBoxDragTarget.TOP_LEFT -> box.right to box.bottom
                BedBoxDragTarget.TOP_RIGHT -> box.left to box.bottom
                BedBoxDragTarget.BOTTOM_LEFT -> box.right to box.top
                BedBoxDragTarget.BOTTOM_RIGHT -> box.left to box.top
                BedBoxDragTarget.INSIDE -> box.left to box.top
            }
            return BedBoxGrab(
                target = target,
                anchorX = anchorX,
                anchorY = anchorY,
                grabOffsetX = cornerPos.x - pointerX,
                grabOffsetY = cornerPos.y - pointerY,
                boxWidth = box.width,
                boxHeight = box.height
            )
        }

        val inside = pointerX in leftPx..rightPx && pointerY in topPx..bottomPx
        if (!inside) return null

        return BedBoxGrab(
            target = BedBoxDragTarget.INSIDE,
            anchorX = box.left,
            anchorY = box.top,
            grabOffsetX = leftPx - pointerX,
            grabOffsetY = topPx - pointerY,
            boxWidth = box.width,
            boxHeight = box.height
        )
    }

    /** Applies the current absolute pointer position using [grab] without drift or jump. */
    fun updateDrag(
        grab: BedBoxGrab,
        pointerX: Float,
        pointerY: Float,
        fitted: FittedRect,
        minSize: Float = PostureConfig.MIN_BED_ROI_SIZE
    ): NormalizedBox {
        val w = fitted.width.coerceAtLeast(1e-6f)
        val h = fitted.height.coerceAtLeast(1e-6f)
        val normX = (pointerX + grab.grabOffsetX - fitted.left) / w
        val normY = (pointerY + grab.grabOffsetY - fitted.top) / h

        return if (grab.target == BedBoxDragTarget.INSIDE) {
            moveBoxClamped(grab.boxWidth, grab.boxHeight, normX, normY, minSize)
        } else {
            normalizeAndClamp(grab.anchorX, grab.anchorY, normX, normY, minSize)
        }
    }

    /**
     * Normalizes arbitrary corner coordinates ([x1],[y1]) and ([x2],[y2]) so crossed corners
     * flip cleanly, clamps to [0..1], and enforces [minSize] in both axes.
     */
    fun normalizeAndClamp(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        minSize: Float = PostureConfig.MIN_BED_ROI_SIZE
    ): NormalizedBox {
        val safeMin = minSize.coerceIn(0f, 1f)
        var left = minOf(x1, x2).coerceIn(0f, 1f)
        var right = maxOf(x1, x2).coerceIn(0f, 1f)
        var top = minOf(y1, y2).coerceIn(0f, 1f)
        var bottom = maxOf(y1, y2).coerceIn(0f, 1f)

        val (adjLeft, adjRight) = enforceMinSpan(left, right, safeMin)
        val (adjTop, adjBottom) = enforceMinSpan(top, bottom, safeMin)
        left = adjLeft
        right = adjRight
        top = adjTop
        bottom = adjBottom

        return NormalizedBox(left, top, right, bottom)
    }

    /** Moves a box of fixed ([width], [height]) to ([newLeft], [newTop]), clamped inside [0..1]. */
    fun moveBoxClamped(
        width: Float,
        height: Float,
        newLeft: Float,
        newTop: Float,
        minSize: Float = PostureConfig.MIN_BED_ROI_SIZE
    ): NormalizedBox {
        val safeW = width.coerceIn(minSize.coerceIn(0f, 1f), 1f)
        val safeH = height.coerceIn(minSize.coerceIn(0f, 1f), 1f)
        val clampedLeft = newLeft.coerceIn(0f, 1f - safeW)
        val clampedTop = newTop.coerceIn(0f, 1f - safeH)
        return NormalizedBox(
            left = clampedLeft,
            top = clampedTop,
            right = clampedLeft + safeW,
            bottom = clampedTop + safeH
        )
    }

    private fun enforceMinSpan(start: Float, end: Float, minSpan: Float): Pair<Float, Float> {
        if (end - start >= minSpan) return start to end
        val center = (start + end) / 2f
        var newStart = center - minSpan / 2f
        var newEnd = center + minSpan / 2f
        if (newStart < 0f) {
            newStart = 0f
            newEnd = minSpan
        } else if (newEnd > 1f) {
            newEnd = 1f
            newStart = 1f - minSpan
        }
        return newStart to newEnd
    }
}
