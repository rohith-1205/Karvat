package karvat.core.posture

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Normalized [0..1] convex quadrilateral covering the bed in analysis-frame coordinates.
 * Vertices are stored in clockwise order around the bed: top-left, top-right, bottom-right,
 * bottom-left (in upright image coordinates where +y points down).
 */
data class BedQuad(
    val topLeft: Point2D,
    val topRight: Point2D,
    val bottomRight: Point2D,
    val bottomLeft: Point2D
) {
    /** Corners in perimeter order: TL, TR, BR, BL. */
    val corners: List<Point2D>
        get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    /** Returns the corner at perimeter index (0=TL, 1=TR, 2=BR, 3=BL). */
    fun cornerAt(index: Int): Point2D = when (index) {
        0 -> topLeft
        1 -> topRight
        2 -> bottomRight
        3 -> bottomLeft
        else -> throw IllegalArgumentException("Corner index must be 0..3; got $index")
    }

    /** Returns a copy with the corner at perimeter [index] replaced by [point]. */
    fun withCorner(index: Int, point: Point2D): BedQuad = when (index) {
        0 -> copy(topLeft = point)
        1 -> copy(topRight = point)
        2 -> copy(bottomRight = point)
        3 -> copy(bottomLeft = point)
        else -> throw IllegalArgumentException("Corner index must be 0..3; got $index")
    }

    /**
     * Returns true if ([x], [y]) lies inside or on the boundary of this convex quadrilateral
     * using consistent-sign cross products along the four directed edges.
     */
    fun contains(x: Float, y: Float): Boolean {
        val eps = PostureConfig.QUAD_EPSILON
        var hasPos = false
        var hasNeg = false
        val pts = corners
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val cross = cross2d(b.x - a.x, b.y - a.y, x - a.x, y - a.y)
            if (cross > eps) hasPos = true
            if (cross < -eps) hasNeg = true
            if (hasPos && hasNeg) return false
        }
        return true
    }

    /** Unsigned area computed with the shoelace formula (in normalized [0..1]² units). */
    fun area(): Float {
        val pts = corners
        var sum = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) * 0.5f
    }

    /** Returns the four edge lengths in perimeter order: TL→TR, TR→BR, BR→BL, BL→TL. */
    fun edgeLengths(): List<Float> = listOf(
        distance(topLeft, topRight),
        distance(topRight, bottomRight),
        distance(bottomRight, bottomLeft),
        distance(bottomLeft, topLeft)
    )

    /** Mean length of the two "side" edges (TL→BL, TR→BR). */
    fun meanSideLength(): Float =
        (distance(topLeft, bottomLeft) + distance(topRight, bottomRight)) * 0.5f

    /** Mean length of the two "end" edges (TL→TR, BL→BR). */
    fun meanEndLength(): Float =
        (distance(topLeft, topRight) + distance(bottomLeft, bottomRight)) * 0.5f

    /**
     * Returns true if all four corner turns bend in the same direction (strictly convex,
     * no collinear or reflex corners).
     */
    fun isConvex(): Boolean {
        val eps = PostureConfig.QUAD_EPSILON
        val pts = corners
        var hasPos = false
        var hasNeg = false
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = cross2d(b.x - a.x, b.y - a.y, c.x - b.x, c.y - b.y)
            if (abs(cross) <= eps) return false
            if (cross > 0f) hasPos = true else hasNeg = true
            if (hasPos && hasNeg) return false
        }
        return true
    }

    /** Returns true if either pair of opposite edges intersects (bowtie/self-crossing quad). */
    fun isSelfIntersecting(): Boolean =
        segmentsIntersect(topLeft, topRight, bottomRight, bottomLeft) ||
            segmentsIntersect(topRight, bottomRight, bottomLeft, topLeft)

    /**
     * Validates that the quad is convex, non-self-intersecting, inside [0..1], has area at least
     * [minArea] of the image, and every edge is at least [minEdge] of the image.
     */
    fun isValid(
        minArea: Float = PostureConfig.MIN_BED_QUAD_AREA,
        minEdge: Float = PostureConfig.MIN_BED_QUAD_EDGE
    ): Boolean {
        val pts = corners
        if (pts.any { !it.x.isFinite() || !it.y.isFinite() }) return false
        if (pts.any { it.x < 0f || it.x > 1f || it.y < 0f || it.y > 1f }) return false
        if (!isConvex()) return false
        if (isSelfIntersecting()) return false
        if (area() < minArea) return false
        if (edgeLengths().any { it < minEdge }) return false
        return true
    }

    /**
     * Returns the unit direction along the bed's longer axis by comparing the mean length of the
     * two side edges (TL→BL, TR→BR) with the two end edges (TL→TR, BL→BR) and averaging the
     * two directed vectors of the longer pair.
     */
    fun longAxis(): Point2D {
        val meanSide = meanSideLength()
        val meanEnd = meanEndLength()
        val (ax, ay) = if (meanSide >= meanEnd) {
            val v1x = bottomLeft.x - topLeft.x
            val v1y = bottomLeft.y - topLeft.y
            val v2x = bottomRight.x - topRight.x
            val v2y = bottomRight.y - topRight.y
            (v1x + v2x) * 0.5f to (v1y + v2y) * 0.5f
        } else {
            val v1x = topRight.x - topLeft.x
            val v1y = topRight.y - topLeft.y
            val v2x = bottomRight.x - bottomLeft.x
            val v2y = bottomRight.y - bottomLeft.y
            (v1x + v2x) * 0.5f to (v1y + v2y) * 0.5f
        }
        val len = hypot(ax, ay)
        if (len < PostureConfig.QUAD_EPSILON) return Point2D(0f, 1f)
        return Point2D(ax / len, ay / len)
    }

    /**
     * Translates all four corners by ([dx], [dy]), clamping the shift so every corner stays inside
     * [0..1] while preserving the exact shape.
     */
    fun translateClamped(dx: Float, dy: Float): BedQuad {
        val pts = corners
        val minX = pts.minOf { it.x }
        val maxX = pts.maxOf { it.x }
        val minY = pts.minOf { it.y }
        val maxY = pts.maxOf { it.y }
        val clampedDx = dx.coerceIn(-minX, 1f - maxX)
        val clampedDy = dy.coerceIn(-minY, 1f - maxY)
        return BedQuad(
            topLeft = Point2D(topLeft.x + clampedDx, topLeft.y + clampedDy),
            topRight = Point2D(topRight.x + clampedDx, topRight.y + clampedDy),
            bottomRight = Point2D(bottomRight.x + clampedDx, bottomRight.y + clampedDy),
            bottomLeft = Point2D(bottomLeft.x + clampedDx, bottomLeft.y + clampedDy)
        )
    }

    /** Returns true if all four corners match [other] within [eps]. */
    fun approxEquals(other: BedQuad, eps: Float = 1e-4f): Boolean =
        abs(topLeft.x - other.topLeft.x) <= eps &&
            abs(topLeft.y - other.topLeft.y) <= eps &&
            abs(topRight.x - other.topRight.x) <= eps &&
            abs(topRight.y - other.topRight.y) <= eps &&
            abs(bottomRight.x - other.bottomRight.x) <= eps &&
            abs(bottomRight.y - other.bottomRight.y) <= eps &&
            abs(bottomLeft.x - other.bottomLeft.x) <= eps &&
            abs(bottomLeft.y - other.bottomLeft.y) <= eps

    companion object {
        /** Full normalized frame [0..1] x [0..1]. */
        val FULL_FRAME = fromRect(BedRoi(0f, 0f, 1f, 1f))

        /** Default inset rectangle shown when calibration starts or resets the shape. */
        val DEFAULT_CALIBRATION = fromRect(BedRoi(0.12f, 0.12f, 0.88f, 0.88f))

        /** Converts a legacy axis-aligned [BedRoi] into a clockwise [BedQuad]. */
        fun fromRect(roi: BedRoi): BedQuad = BedQuad(
            topLeft = Point2D(roi.left, roi.top),
            topRight = Point2D(roi.right, roi.top),
            bottomRight = Point2D(roi.right, roi.bottom),
            bottomLeft = Point2D(roi.left, roi.bottom)
        )

        private fun cross2d(ax: Float, ay: Float, bx: Float, by: Float): Float =
            ax * by - ay * bx

        private fun distance(a: Point2D, b: Point2D): Float =
            hypot(b.x - a.x, b.y - a.y)

        private fun segmentsIntersect(a: Point2D, b: Point2D, c: Point2D, d: Point2D): Boolean {
            val eps = PostureConfig.QUAD_EPSILON
            val d1 = cross2d(d.x - c.x, d.y - c.y, a.x - c.x, a.y - c.y)
            val d2 = cross2d(d.x - c.x, d.y - c.y, b.x - c.x, b.y - c.y)
            val d3 = cross2d(b.x - a.x, b.y - a.y, c.x - a.x, c.y - a.y)
            val d4 = cross2d(b.x - a.x, b.y - a.y, d.x - a.x, d.y - a.y)

            if (((d1 > eps && d2 < -eps) || (d1 < -eps && d2 > eps)) &&
                ((d3 > eps && d4 < -eps) || (d3 < -eps && d4 > eps))
            ) {
                return true
            }
            if (abs(d1) <= eps && onSegment(c, d, a)) return true
            if (abs(d2) <= eps && onSegment(c, d, b)) return true
            if (abs(d3) <= eps && onSegment(a, b, c)) return true
            if (abs(d4) <= eps && onSegment(a, b, d)) return true
            return false
        }

        private fun onSegment(a: Point2D, b: Point2D, p: Point2D): Boolean {
            val eps = PostureConfig.QUAD_EPSILON
            return p.x >= minOf(a.x, b.x) - eps &&
                p.x <= maxOf(a.x, b.x) + eps &&
                p.y >= minOf(a.y, b.y) - eps &&
                p.y <= maxOf(a.y, b.y) + eps
        }
    }
}
