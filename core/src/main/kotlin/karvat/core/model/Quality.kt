package karvat.core.model

/** Quality assessment of a single camera frame before or during posture classification. */
enum class Quality {
    OK,
    NO_PERSON,
    LOW_VISIBILITY,
    TOO_SMALL,
    LOW_CONFIDENCE
}
