package karvat.core.posture

/** Posture-classification thresholds and constants; kept separate from Config.kt. */
object PostureConfig {
    /** Minimum mean visibility of shoulders and hips (starting value, tune on dataset). */
    const val MIN_CORE_VIS = 0.5f

    /** Core visibility threshold shown as good/mint during camera placement (starting value, tune on dataset). */
    const val GOOD_CORE_VIS = 0.7f

    /** Minimum normalized torso length before a pose is considered too small (starting value, tune on dataset). */
    const val MIN_TORSO_LEN = 0.08f

    /** Minimum classifier confidence before reporting UNCLEAR/LOW_CONFIDENCE (starting value, tune on dataset). */
    const val MIN_CONFIDENCE = 0.70f

    /** Normalized shoulder-width threshold at or above which posture is SUPINE (starting value, tune on dataset). */
    const val SUPINE_SHOULDER_WIDTH = 0.50f

    /** Shoulder-width margin over which confidence ramps from 0.5 to 1.0 (starting value, tune on dataset). */
    const val CONFIDENCE_MARGIN_SCALE = 0.40f

    /** Nose-offset magnitude at which left/right confidence reaches full margin weight (starting value, tune on dataset). */
    const val SIDE_NOSE_OFFSET_FULL_CONFIDENCE = 0.15f

    /** Minimum torso length guard below which body-frame normalization is undefined (starting value, tune on dataset). */
    const val TORSO_LEN_EPSILON = 1e-4f
}
