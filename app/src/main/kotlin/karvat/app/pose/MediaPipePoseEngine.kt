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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * MediaPipe Tasks Vision Pose Landmarker implementation in LIVE_STREAM mode.
 * Thread-safe across analyzer and UI lifecycles, never throws on missing assets or delegate
 * errors, and exposes observable requested/active backend state + GPU failure reason.
 */
class MediaPipePoseEngine(
    private val context: Context,
    useGpu: Boolean = false,
    private val onGpuFallback: ((String) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) : PoseEngine {

    @Volatile
    private var landmarker: PoseLandmarker? = null

    @Volatile
    private var resultCallback: ((PoseFrame) -> Unit)? = null

    private val startTimesMs = ConcurrentHashMap<Long, Long>()
    private val engineLock = Any()

    @Volatile
    private var gpuEnabled = useGpu

    private val _requestedBackend = MutableStateFlow(if (useGpu) BACKEND_GPU else BACKEND_CPU)
    val requestedBackendFlow: StateFlow<String> = _requestedBackend.asStateFlow()

    private val _activeBackend = MutableStateFlow(BACKEND_CPU)
    val activeBackendFlow: StateFlow<String> = _activeBackend.asStateFlow()

    private val _lastGpuError = MutableStateFlow<String?>(null)
    val lastGpuErrorFlow: StateFlow<String?> = _lastGpuError.asStateFlow()

    private val _lastStartError = MutableStateFlow<String?>(null)
    val lastStartErrorFlow: StateFlow<String?> = _lastStartError.asStateFlow()

    override var backend: String = BACKEND_CPU
        private set

    override fun start(onResult: (PoseFrame) -> Unit) {
        synchronized(engineLock) {
            resultCallback = onResult
            closeLandmarkerOnly()
            _lastStartError.value = null
            _requestedBackend.value = if (gpuEnabled) BACKEND_GPU else BACKEND_CPU

            if (!assetExists(MODEL_ASSET_PATH)) {
                val msg = "Pose model missing"
                Log.e(TAG, "$msg: $MODEL_ASSET_PATH not found in assets.")
                _lastStartError.value = msg
                onError?.invoke(msg)
                return
            }

            if (gpuEnabled) {
                try {
                    landmarker = createLandmarker(Delegate.GPU)
                    backend = BACKEND_GPU
                    _activeBackend.value = BACKEND_GPU
                    _lastGpuError.value = null
                    Log.i(TAG, "GPU PoseLandmarker created; waiting for first inference result.")
                    return
                } catch (t: Throwable) {
                    val reason = formatGpuFailureReason("GPU creation failed", t)
                    Log.e(TAG, "$reason\n${Log.getStackTraceString(t)}", t)
                    gpuEnabled = false
                    _lastGpuError.value = reason
                    onGpuFallback?.invoke(reason)
                }
            }

            try {
                landmarker = createLandmarker(Delegate.CPU)
                backend = BACKEND_CPU
                _activeBackend.value = BACKEND_CPU
            } catch (t: Throwable) {
                val msg = "Pose engine could not start: ${t.message ?: t.javaClass.simpleName}"
                Log.e(TAG, msg, t)
                landmarker = null
                backend = BACKEND_CPU
                _activeBackend.value = BACKEND_CPU
                _lastStartError.value = msg
                onError?.invoke(msg)
            }
        }
    }

    /**
     * Switches between GPU and CPU at runtime, recreating the landmarker and updating observable
     * backend state immediately. Returns `true` if the requested backend became active.
     */
    fun switchBackend(requestGpu: Boolean): Boolean {
        _requestedBackend.value = if (requestGpu) BACKEND_GPU else BACKEND_CPU
        val cb = resultCallback
        gpuEnabled = requestGpu
        if (cb == null) {
            return !requestGpu
        }
        start(cb)
        return !requestGpu || backend == BACKEND_GPU
    }

    override fun process(frame: Bitmap, timeMs: Long) {
        // Hold engineLock across active-landmarker check and detectAsync so close() cannot race.
        synchronized(engineLock) {
            pruneStaleTimestamps()
            val activeLandmarker = landmarker ?: return
            startTimesMs[timeMs] = SystemClock.elapsedRealtime()
            try {
                val mpImage = BitmapImageBuilder(frame).build()
                activeLandmarker.detectAsync(mpImage, timeMs)
            } catch (t: Throwable) {
                startTimesMs.remove(timeMs)
                if (backend == BACKEND_GPU) {
                    val reason = formatGpuFailureReason("GPU inference failed", t)
                    Log.e(TAG, "$reason\n${Log.getStackTraceString(t)}", t)
                    fallbackToCpuLocked(reason)
                } else {
                    Log.e(TAG, "Pose detectAsync failed on CPU.", t)
                }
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

    private fun assetExists(path: String): Boolean =
        try {
            context.assets.open(path).use { true }
        } catch (_: IOException) {
            false
        } catch (_: Throwable) {
            false
        }

    private fun closeLandmarkerOnly() {
        try {
            landmarker?.close()
        } catch (_: Throwable) {
        }
        landmarker = null
    }

    private fun fallbackToCpuRuntime(reason: String) {
        synchronized(engineLock) {
            fallbackToCpuLocked(reason)
        }
    }

    private fun fallbackToCpuLocked(reason: String) {
        if (resultCallback == null || backend == BACKEND_CPU) return
        gpuEnabled = false
        _lastGpuError.value = reason
        closeLandmarkerOnly()
        try {
            landmarker = createLandmarker(Delegate.CPU)
            backend = BACKEND_CPU
            _activeBackend.value = BACKEND_CPU
            onGpuFallback?.invoke(reason)
        } catch (t: Throwable) {
            val msg = "Pose engine could not start: ${t.message ?: t.javaClass.simpleName}"
            Log.e(TAG, msg, t)
            _lastStartError.value = msg
            onError?.invoke(msg)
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
                Log.e(TAG, "MediaPipe PoseLandmarker error on $backend\n${Log.getStackTraceString(error)}", error)
                if (backend == BACKEND_GPU) {
                    val reason = formatGpuFailureReason("GPU runtime error", error)
                    fallbackToCpuRuntime(reason)
                } else {
                    val msg = "Pose engine could not start: ${error.message ?: error.javaClass.simpleName}"
                    _lastStartError.value = msg
                    onError?.invoke(msg)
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
                val vis = lm.visibility().orElse(0f)
                Landmark(
                    x = lm.x(),
                    y = lm.y(),
                    visibility = vis,
                    z = lm.z(),
                    presence = lm.presence().orElse(vis)
                )
            }
        }
        val worldPoses = result.worldLandmarks().map { poseLandmarks ->
            poseLandmarks.map { lm ->
                val vis = lm.visibility().orElse(0f)
                Landmark(
                    x = lm.x(),
                    y = lm.y(),
                    visibility = vis,
                    z = lm.z(),
                    presence = lm.presence().orElse(vis)
                )
            }
        }

        resultCallback?.invoke(
            PoseFrame(
                timeMs = timestampMs,
                poses = poses,
                inferenceMs = inferenceMs,
                backend = backend,
                worldPoses = worldPoses
            )
        )
    }

    /** Builds a plain-text GPU failure reason including root cause so Settings/Debug show exact diagnostics. */
    private fun formatGpuFailureReason(stage: String, error: Throwable): String {
        val root = generateSequence(error) { it.cause }.last()
        val detail = root.message?.takeIf { it.isNotBlank() } ?: root.javaClass.simpleName
        return "GPU not available on this phone: $stage — $detail"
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
        // Detect up to 3 people so a standing caregiver never crowds out the patient in PersonPicker.
        private const val NUM_POSES = 3
        private const val MIN_CONFIDENCE = 0.5f
        private const val STALE_PRUNE_THRESHOLD = 32
        private const val STALE_AGE_MS = 10_000L
        const val BACKEND_CPU = "CPU"
        const val BACKEND_GPU = "GPU"
    }
}
