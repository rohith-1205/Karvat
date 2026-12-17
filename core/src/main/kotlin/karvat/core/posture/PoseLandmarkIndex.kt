package karvat.core.posture

/** Named indices for the subset of MediaPipe's 33 pose landmarks used by Karvat. */
object PoseLandmarkIndex {
    const val NOSE = 0
    const val LEFT_EYE = 2
    const val RIGHT_EYE = 5
    const val LEFT_EAR = 7
    const val RIGHT_EAR = 8
    const val LEFT_SHOULDER = 11
    const val RIGHT_SHOULDER = 12
    const val LEFT_HIP = 23
    const val RIGHT_HIP = 24

    /** Total number of landmarks returned by MediaPipe Pose. */
    const val TOTAL_LANDMARKS = 33

    /** Minimum list size required to read every landmark index above safely. */
    const val MIN_REQUIRED_LANDMARKS = RIGHT_HIP + 1
}
