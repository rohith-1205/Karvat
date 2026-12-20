package karvat.app.pose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import karvat.app.camera.CameraConfigStore
import karvat.app.camera.CameraController
import karvat.app.camera.CameraFailureType
import karvat.app.camera.LuminanceStats
import karvat.core.Config
import karvat.core.care.FailureKind
import karvat.core.care.FailurePolicy
import karvat.core.model.PoseFrame
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.posture.DisplayPostureSnapshot
import karvat.core.posture.DisplayPostureTracker
import karvat.core.posture.PostureClassifier
import karvat.core.posture.PostureConfig
import karvat.core.posture.PostureEvaluation
import karvat.core.posture.PosturePipeline
import karvat.core.posture.RuleClassifier
import karvat.core.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Live on-device posture source: CameraController -> MediaPipePoseEngine -> PosturePipeline.
 * Handles runtime camera busy/disconnected retries (every 10 s), permission loss (no retry loop),
 * non-crashing pose-engine errors, thermal throttling/pauses, and CPU/GPU delegate switching.
 */
class CameraPostureSource(
    context: Context,
    private val configStore: CameraConfigStore,
    private val clock: Clock,
    initialDemoMode: Boolean = false
) : PostureSource {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _poseEngineError = MutableStateFlow<String?>(null)
    private val poseEngine = MediaPipePoseEngine(
        context = appContext,
        useGpu = false,
        onGpuFallback = { msg ->
            _backend.value = MediaPipePoseEngine.BACKEND_CPU
            _runtimeNotice.tryEmit(FailureKind.GPU_DELEGATE_FAILED to msg)
        },
        onError = { reason ->
            _poseEngineError.value = reason
            _cameraError.value = reason
            _isActive.value = false
            _runtimeNotice.tryEmit(FailureKind.CAMERA_DISCONNECTED to reason)
        }
    )
    private val cameraController = CameraController(appContext, poseEngine, configStore)

    @Volatile
    private var pipeline = PosturePipeline(RuleClassifier())

    private val displayTracker = DisplayPostureTracker()

    @Volatile
    private var latestCareStateType = karvat.core.care.CareStateType.SETUP

    @Volatile
    private var latestCareStablePosture = karvat.core.model.Posture.UNCLEAR

    @Volatile
    private var policyReportLeftRight = false

    private val _observations = MutableSharedFlow<PostureObservation>(
        replay = 0,
        extraBufferCapacity = OBSERVATION_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val observations: Flow<PostureObservation> = _observations.asSharedFlow()

    private val _runtimeNotice = MutableSharedFlow<Pair<FailureKind, String>>(
        replay = 0,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val runtimeNotice: SharedFlow<Pair<FailureKind, String>> = _runtimeNotice.asSharedFlow()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    private val _permissionMissing = MutableStateFlow(false)
    val permissionMissing: StateFlow<Boolean> = _permissionMissing.asStateFlow()

    private val _backend = MutableStateFlow(MediaPipePoseEngine.BACKEND_CPU)
    val backend: StateFlow<String> = _backend.asStateFlow()

    val requestedBackend: StateFlow<String> = poseEngine.requestedBackendFlow
    val activeBackend: StateFlow<String> = poseEngine.activeBackendFlow
    val lastGpuError: StateFlow<String?> = poseEngine.lastGpuErrorFlow
    val previewFrameSize: StateFlow<Pair<Int, Int>> = cameraController.previewFrameSize
    val latestLuminance: StateFlow<LuminanceStats?> = cameraController.latestLuminance

    /** Optional hook allowing MonitoringSessionHost to force UNCLEAR when PHONE_MOVED is active. */
    @Volatile
    var phoneMovedOverride: Boolean = false

    /** Optional callback invoked with per-frame in-memory luminance stats & pose presence. */
    @Volatile
    var onFrameDiagnostics: ((LuminanceStats?, PostureEvaluation, Long) -> Unit)? = null

    private val _latestFrame = MutableStateFlow<PoseFrame?>(null)
    val latestFrame: StateFlow<PoseFrame?> = _latestFrame.asStateFlow()

    private val _latestPickedPoseIndex = MutableStateFlow<Int?>(null)
    val latestPickedPoseIndex: StateFlow<Int?> = _latestPickedPoseIndex.asStateFlow()

    private val _latestEvaluation = MutableStateFlow<PostureEvaluation?>(null)
    val latestEvaluation: StateFlow<PostureEvaluation?> = _latestEvaluation.asStateFlow()

    private val _displayPosture = MutableStateFlow<DisplayPostureSnapshot?>(null)
    val displayPosture: StateFlow<DisplayPostureSnapshot?> = _displayPosture.asStateFlow()

    private val _burstActive = MutableStateFlow(false)
    val burstActive: StateFlow<Boolean> = _burstActive.asStateFlow()

    @Volatile
    private var burstUntilMs: Long = 0L

    @Volatile
    private var latestConfig: CameraConfig = CameraConfig()
    private var configJob: Job? = null
    private var retryJob: Job? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var attachedPreviewView: PreviewView? = null
    private var started = false
    private var demoMode = initialDemoMode
    private var thermalMultiplier = 1
    private var thermalPaused = false
    private var desiredGpu = false

    init {
        applyEffectiveSampleInterval()
    }

    /** Updates sampling interval immediately when demo mode changes. */
    fun setDemoMode(enabled: Boolean) {
        demoMode = enabled
        applyEffectiveSampleInterval()
    }

    /** Updates the active classifier and whether left/right side disambiguation is enabled. */
    fun setModelSelection(classifier: PostureClassifier, reportLeftRight: Boolean) {
        val nextPipeline = PosturePipeline(classifier)
        nextPipeline.setSampleIntervalMs(effectiveSampleIntervalMs())
        pipeline = nextPipeline
        policyReportLeftRight = reportLeftRight
    }

    /** Clears stabilizer and Home display hold after any calibration change (no float equality check). */
    fun onCalibrationChanged() {
        pipeline.onCalibrationChanged()
        displayTracker.reset()
        _displayPosture.value = null
    }

    /** Updates read-only CareEngine snapshot used purely to render Home's "Now seeing" state. */
    fun updateCareStateForDisplay(
        stateType: karvat.core.care.CareStateType,
        stablePosture: karvat.core.model.Posture
    ) {
        val enteredViewLost = stateType == karvat.core.care.CareStateType.VIEW_LOST &&
            latestCareStateType != karvat.core.care.CareStateType.VIEW_LOST
        latestCareStateType = stateType
        latestCareStablePosture = stablePosture
        if (enteredViewLost) {
            pipeline.onTrackingLost()
            displayTracker.reset()
        }
    }

    /** Applies user GPU preference, respecting any prior permanent GPU failure on this phone. */
    fun setGpuPreference(preferGpu: Boolean, gpuBlockedMessage: String?) {
        val nextGpu = preferGpu && gpuBlockedMessage == null
        if (desiredGpu == nextGpu) return
        desiredGpu = nextGpu
        if (started && _isActive.value) {
            switchBackend(nextGpu)
        }
    }

    /** Applies thermal interval multiplier (`1` normal, `2` warm/MODERATE). */
    fun setThermalMultiplier(multiplier: Int) {
        thermalMultiplier = multiplier.coerceAtLeast(1)
        applyEffectiveSampleInterval()
    }

    /** Pauses or resumes camera inference for thermal SEVERE+ protection. */
    fun setThermalPaused(paused: Boolean) {
        if (thermalPaused == paused) return
        thermalPaused = paused
        if (paused) {
            retryJob?.cancel()
            retryJob = null
            unbindCamera()
            _cameraError.value = "Paused: phone hot"
        } else {
            val owner = lifecycleOwner
            if (started && owner != null) {
                attemptBind(owner)
            }
        }
    }

    /** Switches MediaPipe delegate between CPU and GPU immediately. */
    fun switchBackend(useGpu: Boolean): Boolean {
        desiredGpu = useGpu
        val ok = poseEngine.switchBackend(useGpu)
        _backend.value = poseEngine.backend
        return ok
    }

    fun currentSampleIntervalMs(): Long = effectiveSampleIntervalMs()

    /** Re-checks CAMERA permission (e.g. after returning from permission prompt). */
    fun recheckPermissionAndBind() {
        val owner = lifecycleOwner ?: return
        if (started && !thermalPaused) {
            attemptBind(owner)
        }
    }

    /** Attaches the active UI [LifecycleOwner] and binds the camera if monitoring is started. */
    fun attachLifecycle(owner: LifecycleOwner) {
        lifecycleOwner = owner
        if (started && !thermalPaused) {
            attemptBind(owner)
        }
    }

    /**
     * Attaches or clears the live Home [PreviewView] on this SAME CameraX binding so there is
     * never a second camera user or "Camera busy" error. Passing null hides the preview while
     * keeping pose analysis and monitoring running uninterrupted.
     */
    fun attachPreview(previewView: PreviewView?) {
        if (attachedPreviewView === previewView) return
        attachedPreviewView = previewView
        val owner = lifecycleOwner ?: return
        if (started && !thermalPaused && _isActive.value && hasCameraPermission()) {
            cameraController.bind(
                lifecycleOwner = owner,
                previewView = previewView,
                onFailure = { failureType, _ ->
                    handleCameraFailure(failureType, owner)
                },
                onError = { _ -> }
            )
        }
    }

    /** Detaches the UI [LifecycleOwner] and unbinds CameraX to avoid leaking Activity references. */
    fun detachLifecycle() {
        retryJob?.cancel()
        retryJob = null
        unbindCamera()
        lifecycleOwner = null
        attachedPreviewView = null
    }

    override fun start() {
        started = true
        if (configJob == null) {
            configJob = scope.launch {
                configStore.configFlow.collect { config ->
                    latestConfig = config
                }
            }
        }
        val owner = lifecycleOwner
        if (owner != null && !thermalPaused) {
            attemptBind(owner)
        }
    }

    override fun stop() {
        started = false
        retryJob?.cancel()
        retryJob = null
        unbindCamera()
        configJob?.cancel()
        configJob = null
    }

    /** Permanently frees the camera executor and coroutine scope when the owner ViewModel clears. */
    fun release() {
        stop()
        lifecycleOwner = null
        cameraController.release()
        scope.cancel()
    }

    private fun attemptBind(owner: LifecycleOwner) {
        if (!hasCameraPermission()) {
            retryJob?.cancel()
            retryJob = null
            unbindCamera()
            _permissionMissing.value = true
            val action = FailurePolicy.decide(FailureKind.CAMERA_PERMISSION_MISSING)
            _cameraError.value = action.statusMessage
            _runtimeNotice.tryEmit(
                FailureKind.CAMERA_PERMISSION_MISSING to (action.statusMessage ?: "Camera permission needed")
            )
            return
        }

        _permissionMissing.value = false
        _poseEngineError.value = null
        _cameraError.value = null
        retryJob?.cancel()
        retryJob = null

        poseEngine.start { frame ->
            _backend.value = frame.backend
            val effectiveConfig = latestConfig.copy(reportLeftRight = policyReportLeftRight)
            val evaluation = pipeline.evaluate(frame, effectiveConfig)
            updateBurstSampling(evaluation.movementSuspected, frame.timeMs)
            _latestFrame.value = frame
            _latestPickedPoseIndex.value = evaluation.pickedPoseIndex
            _latestEvaluation.value = evaluation
            // Use frame.timeMs (monotonic SystemClock.elapsedRealtime) for DisplayPostureTracker,
            // never wall-clock time. Held display labels are NEVER sent to CareEngine.
            _displayPosture.value = displayTracker.update(
                observation = evaluation.observation,
                careStateType = latestCareStateType,
                careStablePosture = latestCareStablePosture,
                unclearReason = evaluation.unclearReason,
                monotonicTimeMs = frame.timeMs
            )
            val rawObservation = evaluation.observation.copy(timeMs = clock.now())
            onFrameDiagnostics?.invoke(cameraController.latestLuminance.value, evaluation, rawObservation.timeMs)
            // While PHONE_MOVED is active, emit UNCLEAR so shifted views can never cause false turns.
            val observation = if (phoneMovedOverride) {
                rawObservation.copy(
                    posture = karvat.core.model.Posture.UNCLEAR,
                    confidence = 0f,
                    quality = karvat.core.model.Quality.LOW_VISIBILITY,
                    suggestedSide = null
                )
            } else {
                rawObservation
            }
            _observations.tryEmit(observation)
        }

        if (_poseEngineError.value != null) {
            // Pose engine failed to start (e.g. missing asset); keep VIEW_LOST without crashing.
            _isActive.value = false
            return
        }

        if (desiredGpu && poseEngine.backend != MediaPipePoseEngine.BACKEND_GPU) {
            poseEngine.switchBackend(requestGpu = true)
        }
        _backend.value = poseEngine.backend
        applyEffectiveSampleInterval()

        cameraController.bind(
            lifecycleOwner = owner,
            previewView = attachedPreviewView,
            onFailure = { failureType, _ ->
                handleCameraFailure(failureType, owner)
            },
            onError = { _ -> }
        )
        _isActive.value = true
    }

    private fun handleCameraFailure(failureType: CameraFailureType, owner: LifecycleOwner) {
        val kind = when (failureType) {
            CameraFailureType.BUSY -> FailureKind.CAMERA_BUSY
            CameraFailureType.DISCONNECTED -> FailureKind.CAMERA_DISCONNECTED
        }
        val action = FailurePolicy.decide(kind)
        unbindCamera()
        val message = action.statusMessage ?: "Camera unavailable"
        _cameraError.value = message
        _runtimeNotice.tryEmit(kind to message)

        val retryMs = action.retryEveryMs ?: return
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            delay(retryMs)
            retryJob = null
            if (started && !thermalPaused && lifecycleOwner === owner) {
                attemptBind(owner)
            }
        }
    }

    private fun unbindCamera() {
        _isActive.value = false
        pipeline.onTrackingLost()
        displayTracker.reset()
        cameraController.unbind()
        poseEngine.close()
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun updateBurstSampling(movementSuspected: Boolean, monotonicTimeMs: Long) {
        if (movementSuspected) {
            burstUntilMs = maxOf(burstUntilMs, monotonicTimeMs + PostureConfig.BURST_DURATION_MS)
            if (!_burstActive.value) {
                _burstActive.value = true
                applyEffectiveSampleInterval()
            }
        } else if (_burstActive.value && monotonicTimeMs >= burstUntilMs) {
            _burstActive.value = false
            applyEffectiveSampleInterval()
        }
    }

    private fun effectiveSampleIntervalMs(): Long {
        val base = if (_burstActive.value) {
            PostureConfig.FAST_SAMPLE_MS
        } else if (demoMode) {
            Config.SAMPLE_MS_DEMO
        } else {
            Config.SAMPLE_MS_CARE
        }
        return base * thermalMultiplier
    }

    private fun applyEffectiveSampleInterval() {
        val effectiveMs = effectiveSampleIntervalMs()
        cameraController.setSampleIntervalMs(effectiveMs)
        pipeline.setSampleIntervalMs(effectiveMs)
        displayTracker.setSampleIntervalMs(effectiveMs)
    }

    private companion object {
        const val OBSERVATION_BUFFER = 16
    }
}
