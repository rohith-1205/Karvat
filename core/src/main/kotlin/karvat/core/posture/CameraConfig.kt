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

/** Saved camera orientation, free 4-corner bed quad, side sign, and optional 3D references. */
data class CameraConfig(
    val bedQuad: BedQuad = BedQuad.FULL_FRAME,
    val extraRotationDeg: Int = 0,
    /** Derived sign of leftRollRefDeg when recorded; retained for legacy & LR model compatibility. */
    val sideSign: Int = 1,
    val reportLeftRight: Boolean = false,
    /** Calibrated chest normal recorded while the patient lies supine (for Rules v1 3D). */
    val supineNormalRef: Vec3? = null,
    /** Calibrated signed roll angle (deg) recorded while the patient lies on their LEFT side. */
    val leftRollRefDeg: Float? = null,
    /** Calibrated signed roll angle (deg) recorded while the patient lies on their RIGHT side. */
    val rightRollRefDeg: Float? = null,
    /** Calibrated accelerometer gravity vector saved with the bed setup for PHONE_MOVED checks. */
    val calibGravity: Vec3? = null,
    /** Calibrated normalized torso center saved with the bed setup for PHONE_MOVED checks. */
    val calibTorsoCenter: Point2D? = null
) {
    /** True when both LEFT and RIGHT side roll references have been calibrated for this phone/bed. */
    fun hasBothSideRefs(): Boolean = leftRollRefDeg != null && rightRollRefDeg != null

    /** True when at least one side roll reference is recorded (enables nearest-reference mode). */
    fun hasAnySideRef(): Boolean = leftRollRefDeg != null || rightRollRefDeg != null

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
