package karvat.core.posture

import karvat.core.model.Posture

/** Classifier turning body-frame [Features] into a [Posture] label and confidence in [0..1]. */
interface PostureClassifier {
    fun classify(f: Features, config: CameraConfig): Pair<Posture, Float>
}
