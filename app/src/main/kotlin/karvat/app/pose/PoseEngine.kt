package karvat.app.pose

import android.graphics.Bitmap
import karvat.core.model.PoseFrame

/** On-device pose estimation engine contract. */
interface PoseEngine {
    /** Active compute backend label (e.g. "CPU" or "GPU"). */
    val backend: String

    /** Initialises the engine and registers the frame result callback. */
    fun start(onResult: (PoseFrame) -> Unit)

    /** Submits a single upright RGB frame for asynchronous pose estimation. */
    fun process(frame: Bitmap, timeMs: Long)

    /** Releases underlying model and delegate resources. */
    fun close()
}
