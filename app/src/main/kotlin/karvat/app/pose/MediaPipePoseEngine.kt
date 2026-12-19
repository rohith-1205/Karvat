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

/** MediaPipe Tasks Vision Pose Landmarker implementation in LIVE_STREAM mode with CPU fallback. */
class MediaPipePoseEngine(
    private val context: Context,
    private val useGpu: Boolean = false,
    private val onGpuFallback: ((String) -> Unit)? = null
) : PoseEngine {

    private var landmarker: PoseLandmarker? = null
    private var resultCallback: ((PoseFrame) -> Unit)? = null
    private val startTimesMs = ConcurrentHashMap<Long, Long>()
    private val engineLock = Any()

    @Volatile
    private var gpuEnabled = useGpu

    override var backend: String = BACKEND_CPU
        private set

    override fun start(onResult: (PoseFrame) -> Unit) {
        synchronized(engineLock) {
            resultCallback = onResult
            closeLandmarkerOnly()

            if (gpuEnabled) {
                try {
                    landmarker = createLandmarker(Delegate.GPU)
                    backend = BACKEND_GPU
                    return
                } catch (t: Throwable) {
                    Log.w(TAG, "GPU delegate initialization failed; falling back to CPU.", t)
                    gpuEnabled = false
                    onGpuFallback?.invoke("GPU unavailable — running on CPU")
                }
            }

            landmarker = createLandmarker(Delegate.CPU)
            backend = BACKEND_CPU
        }
    }

    /**
     * Switches between GPU and CPU at runtime (e.g. for live camera benchmarks).
     * Returns `true` if the requested backend became active, or `false` if GPU fell back to CPU.
     */
    fun switchBackend(requestGpu: Boolean): Boolean {
        val cb = resultCallback ?: return false
        gpuEnabled = requestGpu
        start(cb)
        return !requestGpu || backend == BACKEND_GPU
    }

    override fun process(frame: Bitmap, timeMs: Long) {
        pruneStaleTimestamps()
        val activeLandmarker = landmarker ?: return
        startTimesMs[timeMs] = SystemClock.elapsedRealtime()
        try {
            val mpImage = BitmapImageBuilder(frame).build()
            activeLandmarker.detectAsync(mpImage, timeMs)
        } catch (t: Throwable) {
            startTimesMs.remove(timeMs)
            if (backend == BACKEND_GPU) {
                Log.w(TAG, "GPU detectAsync failed at runtime; recreating engine on CPU.", t)
                fallbackToCpuRuntime()
            } else {
                Log.e(TAG, "Pose detectAsync failed on CPU.", t)
            }
        }
    }

    override fun close() {
        synchronized(engineLock) {
            resultCallback = null
            startTimesMs.clear()
            closeLandmarkerOnly()
        }
    }

    private fun closeLandmarkerOnly() {
        try {
            landmarker?.close()
        } catch (_: Throwable) {
        }
        landmarker = null
    }

    private fun fallbackToCpuRuntime() {
        val cb = resultCallback ?: return
        synchronized(engineLock) {
            if (backend == BACKEND_CPU) return
            gpuEnabled = false
            closeLandmarkerOnly()
            try {
                landmarker = createLandmarker(Delegate.CPU)
                backend = BACKEND_CPU
                onGpuFallback?.invoke("GPU delegate failed at runtime — switched to CPU")
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to recreate PoseLandmarker on CPU.", t)
            }
        }
        // Keep callback wired even if synchronized block ran while starting.
        if (resultCallback == null) {
            resultCallback = cb
        }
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
                if (backend == BACKEND_GPU) {
                    fallbackToCpuRuntime()
                }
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

    /** Prevents unbounded map growth if MediaPipe drops frames over long sessions. */
    private fun pruneStaleTimestamps() {
        if (startTimesMs.size < STALE_PRUNE_THRESHOLD) return
        val cutoff = SystemClock.elapsedRealtime() - STALE_AGE_MS
        val iter = startTimesMs.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value < cutoff) {
                iter.remove()
            }
        }
    }

    companion object {
        private const val TAG = "MediaPipePoseEngine"
        private const val MODEL_ASSET_PATH = "pose_landmarker_lite.task"
        private const val NUM_POSES = 2
        private const val MIN_CONFIDENCE = 0.5f
        private const val STALE_PRUNE_THRESHOLD = 32
        private const val STALE_AGE_MS = 10_000L
        const val BACKEND_CPU = "CPU"
        const val BACKEND_GPU = "GPU"
    }
}
