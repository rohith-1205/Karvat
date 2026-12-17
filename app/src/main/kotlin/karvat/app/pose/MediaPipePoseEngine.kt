package karvat.app.pose

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import karvat.core.model.Landmark
import karvat.core.model.PoseFrame
import java.util.concurrent.ConcurrentHashMap

/** MediaPipe Tasks Vision Pose Landmarker implementation in LIVE_STREAM mode. */
class MediaPipePoseEngine(
    private val context: Context,
    private val useGpu: Boolean = false
) : PoseEngine {

    private var landmarker: PoseLandmarker? = null
    private var resultCallback: ((PoseFrame) -> Unit)? = null
    private val startTimesMs = ConcurrentHashMap<Long, Long>()

    override var backend: String = BACKEND_CPU
        private set

    override fun start(onResult: (PoseFrame) -> Unit) {
        resultCallback = onResult
        closeLandmarkerOnly()

        if (useGpu) {
            try {
                landmarker = createLandmarker(Delegate.GPU)
                backend = BACKEND_GPU
                return
            } catch (t: Throwable) {
                // GPU delegate may be unavailable on emulators or older devices; fall back to CPU.
                Log.w(TAG, "GPU delegate initialisation failed; falling back to CPU.", t)
            }
        }

        landmarker = createLandmarker(Delegate.CPU)
        backend = BACKEND_CPU
    }

    override fun process(frame: Bitmap, timeMs: Long) {
        val activeLandmarker = landmarker ?: return
        startTimesMs[timeMs] = SystemClock.elapsedRealtime()
        val mpImage = BitmapImageBuilder(frame).build()
        activeLandmarker.detectAsync(mpImage, timeMs)
    }

    override fun close() {
        resultCallback = null
        startTimesMs.clear()
        closeLandmarkerOnly()
    }

    private fun closeLandmarkerOnly() {
        landmarker?.close()
        landmarker = null
    }

    private fun createLandmarker(delegate: Delegate): PoseLandmarker {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET_PATH)
            .setDelegate(delegate)
            .build()

        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(NUM_POSES)
            .setMinPoseDetectionConfidence(MIN_CONFIDENCE)
            .setMinPosePresenceConfidence(MIN_CONFIDENCE)
            .setMinTrackingConfidence(MIN_CONFIDENCE)
            .setResultListener { result, _ -> handleResult(result) }
            .setErrorListener { error ->
                Log.e(TAG, "MediaPipe PoseLandmarker error on $backend", error)
            }
            .build()

        return PoseLandmarker.createFromOptions(context, options)
    }

    private fun handleResult(result: PoseLandmarkerResult) {
        val timestampMs = result.timestampMs()
        val startedAt = startTimesMs.remove(timestampMs)
        val inferenceMs = if (startedAt != null) {
            (SystemClock.elapsedRealtime() - startedAt).toInt().coerceAtLeast(0)
        } else {
            0
        }

        val poses = result.landmarks().map { poseLandmarks ->
            poseLandmarks.map { lm ->
                Landmark(
                    x = lm.x(),
                    y = lm.y(),
                    visibility = lm.visibility().orElse(0f)
                )
            }
        }

        resultCallback?.invoke(
            PoseFrame(
                timeMs = timestampMs,
                poses = poses,
                inferenceMs = inferenceMs,
                backend = backend
            )
        )
    }

    companion object {
        private const val TAG = "MediaPipePoseEngine"
        private const val MODEL_ASSET_PATH = "pose_landmarker_lite.task"
        private const val NUM_POSES = 2
        private const val MIN_CONFIDENCE = 0.5f
        const val BACKEND_CPU = "CPU"
        const val BACKEND_GPU = "GPU"
    }
}
