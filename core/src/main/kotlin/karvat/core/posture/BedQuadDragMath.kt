package karvat.core.posture

import kotlin.math.hypot

/** Which part of the 4-corner bed quad the user grabbed. */
enum class BedQuadDragTarget(val cornerIndex: Int?) {
    TOP_LEFT(0),
    TOP_RIGHT(1),
    BOTTOM_RIGHT(2),
    BOTTOM_LEFT(3),
    INSIDE(null)
}

/** Immutable snapshot captured at pointer-down so drags never jump or drift. */
data class BedQuadGrab(
    val target: BedQuadDragTarget,
    val startQuad: BedQuad,
    /** Pixel delta from pointer to grabbed corner (0 for INSIDE drags). */
    val grabOffsetX: Float,
    val grabOffsetY: Float,
    /** Initial pointer position in screen pixels (used for INSIDE translation). */
    val pointerStartX: Float,
    val pointerStartY: Float
)

/** Result of applying one drag sample to a [BedQuad]. */
data class BedQuadDragResult(
    val quad: BedQuad,
    /** True when the requested corner move was rejected to keep the quad valid. */
    val blocked: Boolean
)

/**
 * Pure Kotlin hit-testing and drag math for a free 4-corner convex bed quadrilateral.
 * Each corner moves independently; moves that would make the quad non-convex, self-intersecting,
 * or too small are blocked at the last valid position so corners never swap or flip.
 */
object BedQuadDragMath {

    /**
     * Hit-tests the four corners within [touchRadiusPx] (nearest handle wins), falling back to
     * [BedQuadDragTarget.INSIDE] when the pointer lies inside the quad.
     */
    fun beginGrab(
        quad: BedQuad,
        pointerX: Float,
        pointerY: Float,
        fitted: FittedRect,
        touchRadiusPx: Float
    ): BedQuadGrab? {
        val cornerTargets = listOf(
            BedQuadDragTarget.TOP_LEFT,
            BedQuadDragTarget.TOP_RIGHT,
            BedQuadDragTarget.BOTTOM_RIGHT,
            BedQuadDragTarget.BOTTOM_LEFT
        )

        var bestTarget: BedQuadDragTarget? = null
        var bestCornerPx: Point2D? = null
        var bestDist = Float.MAX_VALUE

        for (target in cornerTargets) {
            val idx = target.cornerIndex ?: continue
            val normCorner = quad.cornerAt(idx)
            val cornerPx = Point2D(
                x = fitted.left + normCorner.x * fitted.width,
                y = fitted.top + normCorner.y * fitted.height
            )
            val dist = hypot(pointerX - cornerPx.x, pointerY - cornerPx.y)
            if (dist <= touchRadiusPx && dist < bestDist) {
                bestDist = dist
                bestTarget = target
                bestCornerPx = cornerPx
            }
        }

        if (bestTarget != null && bestCornerPx != null) {
            return BedQuadGrab(
                target = bestTarget,
                startQuad = quad,
                grabOffsetX = bestCornerPx.x - pointerX,
                grabOffsetY = bestCornerPx.y - pointerY,
                pointerStartX = pointerX,
                pointerStartY = pointerY
            )
        }

        val w = fitted.width.coerceAtLeast(1e-6f)
        val h = fitted.height.coerceAtLeast(1e-6f)
        val normX = (pointerX - fitted.left) / w
        val normY = (pointerY - fitted.top) / h
        if (!quad.contains(normX, normY)) return null

        return BedQuadGrab(
            target = BedQuadDragTarget.INSIDE,
            startQuad = quad,
            grabOffsetX = 0f,
            grabOffsetY = 0f,
            pointerStartX = pointerX,
            pointerStartY = pointerY
        )
    }

    /**
     * Applies the current absolute pointer position relative to [grab].
     * - For [BedQuadDragTarget.INSIDE], shifts all four corners together clamped to [0..1].
     * - For a corner, moves only that corner clamped to [0..1]; if the candidate quad would be
     *   invalid, keeps [lastValidQuad] and sets [BedQuadDragResult.blocked] = true.
     */
    fun updateDrag(
        grab: BedQuadGrab,
        lastValidQuad: BedQuad,
        pointerX: Float,
        pointerY: Float,
        fitted: FittedRect,
        minArea: Float = PostureConfig.MIN_BED_QUAD_AREA,
        minEdge: Float = PostureConfig.MIN_BED_QUAD_EDGE
    ): BedQuadDragResult {
        val w = fitted.width.coerceAtLeast(1e-6f)
        val h = fitted.height.coerceAtLeast(1e-6f)

        if (grab.target == BedQuadDragTarget.INSIDE) {
            val dx = (pointerX - grab.pointerStartX) / w
            val dy = (pointerY - grab.pointerStartY) / h
            return BedQuadDragResult(
                quad = grab.startQuad.translateClamped(dx, dy),
                blocked = false
            )
        }

        val cornerIdx = grab.target.cornerIndex ?: return BedQuadDragResult(lastValidQuad, false)
        val normX = ((pointerX + grab.grabOffsetX - fitted.left) / w).coerceIn(0f, 1f)
        val normY = ((pointerY + grab.grabOffsetY - fitted.top) / h).coerceIn(0f, 1f)
        val candidate = lastValidQuad.withCorner(cornerIdx, Point2D(normX, normY))

        return if (candidate.isValid(minArea = minArea, minEdge = minEdge)) {
            BedQuadDragResult(quad = candidate, blocked = false)
        } else {
            BedQuadDragResult(quad = lastValidQuad, blocked = true)
        }
    }
}
