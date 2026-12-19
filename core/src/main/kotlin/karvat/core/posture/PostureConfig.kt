package karvat.core.posture

/** Posture-classification thresholds and constants; kept separate from Config.kt. */
object PostureConfig {
    /** Minimum mean visibility of shoulders and hips (starting value — tune on real data). */
    const val MIN_CORE_VIS = 0.5f

    /** Minimum mean visibility of shoulders and hips for 3D world-landmark orientation (starting value — tune on real data). */
    const val MIN_WORLD_CORE_VIS = 0.5f

    /** Core visibility threshold shown as good/mint during camera placement (starting value — tune on real data). */
    const val GOOD_CORE_VIS = 0.7f

    /** Minimum normalized torso length before a pose is considered too small (starting value — tune on real data). */
    const val MIN_TORSO_LEN = 0.08f

    /** Minimum classifier confidence before reporting UNCLEAR/LOW_CONFIDENCE (starting value — tune on real data). */
    const val MIN_CONFIDENCE = 0.70f

    /** Legacy shoulder-width threshold retained for compatibility (starting value — tune on real data). */
    const val SUPINE_SHOULDER_WIDTH = 0.50f

    /** Perpendicular shoulder-width ratio at or above which the 2D fallback classifies SUPINE (starting value — tune on real data). */
    const val SUPINE_PERP_SHOULDER_WIDTH = 0.50f

    /** Maximum |rollDeg| classified as SUPINE by Rules v1 (3D) (starting value — tune on real data). */
    const val ROLL_SUPINE_MAX_DEG = 35f

    /** Minimum |rollDeg| classified as side-lying by Rules v1 (3D) (starting value — tune on real data). */
    const val ROLL_SIDE_MIN_DEG = 55f

    /** Maximum |rollDeg| classified as side-lying by Rules v1 (3D) (starting value — tune on real data). */
    const val ROLL_SIDE_MAX_DEG = 125f

    /** Nominal centre roll angle for left/right side-lying confidence scaling (starting value — tune on real data). */
    const val ROLL_SIDE_NOMINAL_DEG = 90f

    /** Duration in ms to average chest normals during the supine reference capture step (starting value — tune on real data). */
    const val CALIBRATION_CAPTURE_MS = 3_000L

    /** Shoulder-width margin over which 2D confidence ramps from 0.5 to 1.0 (starting value — tune on real data). */
    const val CONFIDENCE_MARGIN_SCALE = 0.40f

    /** Nose-offset magnitude at which 2D left/right confidence reaches full margin weight (starting value — tune on real data). */
    const val SIDE_NOSE_OFFSET_FULL_CONFIDENCE = 0.15f

    /** Minimum torso length guard below which body-frame normalization is undefined (starting value — tune on real data). */
    const val TORSO_LEN_EPSILON = 1e-4f

    /** Minimum 3D vector length below which normalization is undefined (starting value — tune on real data). */
    const val WORLD_VECTOR_EPSILON = 1e-4f

    /** Minimum fraction of shoulders+hips inside the bed box for a pose to qualify as the patient (starting value — tune on real data). */
    const val MIN_CORE_JOINTS_IN_ROI = 0.75f

    /** Minimum |cos(angle)| between body axis and bed long axis for lying check (starting value — tune on real data). */
    const val MIN_BED_AXIS_ALIGNMENT = 0.50f

    /** Minimum |spine.y| in world coordinates to reject an upright standing/sitting caregiver (starting value — tune on real data). */
    const val UPRIGHT_SPINE_Y_THRESHOLD = 0.78f

    /** Maximum normalized distance used to reward continuity with the patient's previous position (starting value — tune on real data). */
    const val CONTINUITY_MAX_DIST = 0.50f

    /** Minimum bed ROI width/height fraction enforced while dragging corners (starting value — tune on real data). */
    const val MIN_BED_ROI_SIZE = 0.15f
}
