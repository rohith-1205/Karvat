package karvat.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.CameraUnavailableException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import karvat.app.pose.PoseEngine
import karvat.core.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Distinguishes busy-camera contention from hardware disconnection/errors. */
enum class CameraFailureType {
    BUSY,
    DISCONNECTED
}

/** Binds CameraX Preview + ImageAnalysis and forwards throttled, rotated frames to [PoseEngine]. */
class CameraController(
    private val context: Context,
    private val poseEngine: PoseEngine,
    private val configStore: CameraConfigStore? = null
) {
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val throttler = FrameThrottler(Config.SAMPLE_MS_DEMO)
    private val extraRotationDegrees = AtomicInteger(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var configJob: Job? = null
    private var cameraProvider: ProcessCameraProvider? = null

    fun setSampleIntervalMs(intervalMs: Long) {
        throttler.setIntervalMs(intervalMs)
    }

    fun setExtraRotationDegrees(degrees: Int) {
        extraRotationDegrees.set(CameraConfigStore.normalizeRotationDegrees(degrees))
    }

    fun bind(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView? = null,
        onFailure: (CameraFailureType, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        if (configStore != null) {
            configJob?.cancel()
            configJob = scope.launch {
                configStore.configFlow.collect { config ->
                    extraRotationDegrees.set(CameraConfigStore.normalizeRotationDegrees(config.extraRotationDeg))
                }
            }
        }

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener(
            {
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(TARGET_WIDTH, TARGET_HEIGHT),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setResolutionSelector(resolutionSelector)
                        .build()
                        .also { imageAnalysis ->
                            imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                analyzeFrame(imageProxy)
                            }
                        }

                    provider.unbindAll()
                    val boundCamera = if (previewView != null) {
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    } else {
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            analysis
                        )
                    }

                    boundCamera.cameraInfo.cameraState.observe(lifecycleOwner) { camState ->
                        val error = camState.error ?: return@observe
                        val failureType = classifyCameraStateError(error.code)
                        val msg = if (failureType == CameraFailureType.BUSY) {
                            "Camera busy"
                        } else {
                            "Camera unavailable"
                        }
                        Log.w(TAG, "CameraState error code=${error.code}: $msg")
                        onFailure(failureType, msg)
                        onError(msg)
                    }
                } catch (e: Exception) {
                    val failureType = classifyBindException(e)
                    val msg = if (failureType == CameraFailureType.BUSY) {
                        "Camera busy"
                    } else {
                        "Camera unavailable"
                    }
                    Log.e(TAG, "Failed to bind CameraX use cases ($msg)", e)
                    onFailure(failureType, msg)
                    onError(e.message ?: msg)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        try {
            val nowMs = SystemClock.elapsedRealtime()
            if (!throttler.shouldProcess(nowMs)) {
                return
            }

            val uprightBitmap = toRotatedBitmap(
                imageProxy = imageProxy,
                totalRotationDegrees = imageProxy.imageInfo.rotationDegrees + extraRotationDegrees.get()
            )
            poseEngine.process(uprightBitmap, nowMs)
        } finally {
            imageProxy.close()
        }
    }

    private fun toRotatedBitmap(imageProxy: ImageProxy, totalRotationDegrees: Int): Bitmap {
        val bitmap = imageProxy.toBitmap()
        val normalizedRotation = ((totalRotationDegrees % 360) + 360) % 360
        if (normalizedRotation == 0) {
            return bitmap
        }
        val matrix = Matrix().apply { postRotate(normalizedRotation.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) {
            bitmap.recycle()
        }
        return rotated
    }

    /** Unbinds active camera use cases without shutting down the executor so monitoring can resume. */
    fun unbind() {
        configJob?.cancel()
        configJob = null
        cameraProvider?.unbindAll()
    }

    fun release() {
        unbind()
        scope.cancel()
        cameraProvider = null
        analysisExecutor.shutdown()
    }

    private fun classifyCameraStateError(code: Int): CameraFailureType = when (code) {
        CameraState.ERROR_CAMERA_IN_USE,
        CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraFailureType.BUSY
        else -> CameraFailureType.DISCONNECTED
    }

    private fun classifyBindException(e: Throwable): CameraFailureType {
        val message = e.message.orEmpty()
        if (message.contains("in use", ignoreCase = true) ||
            message.contains("busy", ignoreCase = true)
        ) {
            return CameraFailureType.BUSY
        }
        if (e is CameraUnavailableException &&
            e.reason == CameraUnavailableException.CAMERA_IN_USE
        ) {
            return CameraFailureType.BUSY
        }
        return CameraFailureType.DISCONNECTED
    }

    companion object {
        private const val TAG = "CameraController"
        private const val TARGET_WIDTH = 640
        private const val TARGET_HEIGHT = 480
    }
}
