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

    /** Minimum bed ROI width/height fraction enforced while dragging legacy rectangle corners (starting value — tune on real data). */
    const val MIN_BED_ROI_SIZE = 0.15f

    /** Minimum bed quad area fraction of the image (5%) required for a valid 4-corner shape. */
    const val MIN_BED_QUAD_AREA = 0.05f

    /** Minimum edge length fraction of the image (5%) required for every edge of a valid bed quad. */
    const val MIN_BED_QUAD_EDGE = 0.05f

    /** Numerical tolerance for point-in-quad, convexity, and segment-intersection checks. */
    const val QUAD_EPSILON = 1e-6f

    /** Number of recent valid 3D roll samples kept by PostureStabilizer (starting value — tune on real blanket clips). */
    const val STABILIZER_BUFFER_SIZE = 5

    /** Minimum fresh valid roll samples required before PostureStabilizer leaves "Settling" (starting value — tune on real blanket clips). */
    const val STABILIZER_MIN_SAMPLES = 3

    /** Consecutive invalid frames that clear the stabilizer buffer and show Unclear (starting value — tune on real blanket clips). */
    const val STABILIZER_MAX_CONSECUTIVE_INVALID = 3

    /** Monotonic milliseconds without a valid frame before clearing the buffer and marking stale (starting value — tune on real blanket clips). */
    const val STABILIZER_MAX_STALE_MS = 5_000L

    /** Multiplier applied to the effective sample interval so care mode (5 s) and thermal throttling (10 s) do not trip stale timeout on normal jitter. */
    const val STABILIZER_STALE_INTERVAL_MULTIPLIER = 2.5

    /** Computes stale timeout scaled with the current effective sampling interval (including thermal multiplier). */
    fun staleTimeoutMsFor(sampleIntervalMs: Long): Long =
        maxOf(STABILIZER_MAX_STALE_MS, (sampleIntervalMs * STABILIZER_STALE_INTERVAL_MULTIPLIER).toLong())

    /** Maximum circular std-dev in degrees before treating roll as covered or unsteady (starting value — tune on real blanket clips). */
    const val STABILIZER_MAX_CIRCULAR_STD_DEG = 20f

    /** Minimum mean of min(visibility, presence) across shoulders and hips for 3D roll (starting value — tune on real blanket clips). */
    const val MIN_CORE_VIS_3D = 0.55f

    /** Minimum valid frames required for "Check left side" in calibration (starting value — tune on real blanket clips). */
    const val CALIBRATION_LEFT_MIN_SAMPLES = 3

    /** Minimum monotonic duration spanned by "Check left side" samples (starting value — tune on real blanket clips). */
    const val CALIBRATION_LEFT_MIN_DURATION_MS = 2_000L

    /** Minimum |medoid roll| in degrees accepted as steady left side in calibration (starting value — tune on real blanket clips). */
    const val CALIBRATION_LEFT_MIN_ROLL_DEG = 55f

    /** Roll magnitude below which calibration prompts the user to turn onto their left side first (starting value — tune on real blanket clips). */
    const val CALIBRATION_LEFT_LOW_ROLL_DEG = 45f

    /** Maximum circular std-dev in degrees allowed for "Check left side" acceptance (starting value — tune on real blanket clips). */
    const val CALIBRATION_LEFT_MAX_STD_DEG = 15f

    /** Normalized hip-midpoint jump above which the stabilizer resets for a new patient (starting value — tune on real blanket clips). */
    const val PATIENT_MATCH_MAX_DIST = 0.25f

    /** Minimum head landmark min(visibility, presence) required for faceFront sign verification. */
    const val MIN_HEAD_VIS_PRES = 0.30f

    /** If dot(chestNormal, faceFront) < this value, flip chestNormal to fix L/R landmark swap. */
    const val FACE_FRONT_FLIP_DOT_THRESHOLD = -0.20f

    /** Maximum circular distance (deg) to the nearest calibrated reference posture. */
    const val REF_MAX_DIST_DEG = 40f

    /** Minimum margin (deg) between the second-nearest and nearest reference posture. */
    const val REF_MARGIN_DEG = 20f

    /** Hysteresis hold distance (deg) to keep the previous stable class between references. */
    const val REF_HOLD_DIST_DEG = 55f

    /** Minimum |roll| (deg) accepted when recording a LEFT or RIGHT reference in Step 4. */
    const val REF_MIN_SIDE_ANGLE_DEG = 40f

    /** Minimum circular separation (deg) between LEFT and RIGHT references to avoid ambiguity. */
    const val REF_MIN_SIDE_SEPARATION_DEG = 70f

    /** Minimum distinct timestamped frames required to record a side reference in Step 4. */
    const val CALIBRATION_SIDE_MIN_SAMPLES = 6

    /** Minimum monotonic duration (ms) spanned by Step 4 side-recording frames. */
    const val CALIBRATION_SIDE_MIN_DURATION_MS = 3_000L

    /** Maximum circular std-dev (deg) allowed when recording a side reference in Step 4. */
    const val CALIBRATION_SIDE_MAX_STD_DEG = 15f

    /** Fast sampling interval (ms) used temporarily whenever movement is suspected. */
    const val FAST_SAMPLE_MS = 500L

    /** Duration (ms) burst sampling remains active after the last movement signal. */
    const val BURST_DURATION_MS = 20_000L

    /** Raw-vs-medoid circular roll difference (deg) that triggers burst sampling. */
    const val MOVEMENT_ROLL_DIFF_DEG = 25f

    /** Circular std-dev (deg) above which burst sampling is triggered. */
    const val MOVEMENT_STD_DEG = 20f

    /** Consecutive agreeing valid samples needed to re-anchor the stabilizer buffer on a real turn. */
    const val REANCHOR_MIN_SAMPLES = 3

    /** Maximum circular std-dev (deg) of the last 3 rolls to allow fast re-anchoring. */
    const val REANCHOR_MAX_STD_DEG = 12f

    /** Minimum jump (deg) between the last 3 rolls' medoid and the full buffer medoid to re-anchor. */
    const val REANCHOR_MIN_JUMP_DEG = 40f
}
