package karvat.core.model

/** Observed lying posture; UNCLEAR and NO_PERSON never count toward a turn. */
enum class Posture {
    SUPINE,
    LEFT_SIDE,
    RIGHT_SIDE,
    SIDE,
    UNCLEAR,
    NO_PERSON;

    /** True only when a clear patient posture was observed. */
    val isValid: Boolean
        get() = this != UNCLEAR && this != NO_PERSON
}
