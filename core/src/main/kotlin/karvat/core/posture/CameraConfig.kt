package karvat.core.posture

/** Normalized [0..1] rectangular region of interest covering the bed in upright pose coordinates. */
data class BedRoi(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    init {
        require(left <= right) { "BedRoi left ($left) must be <= right ($right)" }
        require(top <= bottom) { "BedRoi top ($top) must be <= bottom ($bottom)" }
    }

    /** Returns true if normalized coordinates ([x], [y]) lie within this bed ROI (inclusive). */
    fun contains(x: Float, y: Float): Boolean =
        x in left..right && y in top..bottom
}

/** Saved camera orientation, free 4-corner bed quad, side sign, and optional 3D supine reference. */
data class CameraConfig(
    val bedQuad: BedQuad = BedQuad.FULL_FRAME,
    val extraRotationDeg: Int = 0,
    val sideSign: Int = 1,
    val reportLeftRight: Boolean = false,
    /** Calibrated chest normal recorded while the patient lies supine (for Rules v1 3D). */
    val supineNormalRef: Vec3? = null
) {
    init {
        require(
            extraRotationDeg == 0 ||
                extraRotationDeg == 90 ||
                extraRotationDeg == 180 ||
                extraRotationDeg == 270
        ) {
            "extraRotationDeg must be 0, 90, 180, or 270; got $extraRotationDeg"
        }
        require(sideSign == 1 || sideSign == -1) {
            "sideSign must be +1 or -1; got $sideSign"
        }
    }
}
