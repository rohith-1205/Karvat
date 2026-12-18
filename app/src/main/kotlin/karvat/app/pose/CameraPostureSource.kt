package karvat.app.pose

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import karvat.app.camera.CameraConfigStore
import karvat.app.camera.CameraController
import karvat.core.Config
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.posture.PostureClassifier
import karvat.core.posture.PosturePipeline
import karvat.core.posture.RuleClassifier
import karvat.core.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Live on-device posture source: CameraController -> MediaPipePoseEngine -> PosturePipeline.
 * Stamps each emitted observation with [clock] so CareEngine timers and Debouncer share one timebase.
 */
class CameraPostureSource(
    context: Context,
    private val configStore: CameraConfigStore,
    private val clock: Clock,
    initialDemoMode: Boolean = false
) : PostureSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val poseEngine = MediaPipePoseEngine(context, useGpu = false)
    private val cameraController = CameraController(context, poseEngine, configStore)

    @Volatile
    private var pipeline = PosturePipeline(RuleClassifier())

    private val _observations = MutableSharedFlow<PostureObservation>(
        replay = 0,
        extraBufferCapacity = OBSERVATION_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val observations: Flow<PostureObservation> = _observations.asSharedFlow()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    @Volatile
    private var latestConfig: CameraConfig = CameraConfig()
    private var configJob: Job? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var started = false
    private var demoMode = initialDemoMode

    init {
        cameraController.setSampleIntervalMs(sampleIntervalFor(demoMode))
    }

    /** Updates sampling interval immediately when demo mode changes. */
    fun setDemoMode(enabled: Boolean) {
        demoMode = enabled
        cameraController.setSampleIntervalMs(sampleIntervalFor(enabled))
    }

    /** Swaps the active classifier (e.g. Rules v0 vs LR v1) live. */
    fun setClassifier(classifier: PostureClassifier) {
        pipeline = PosturePipeline(classifier)
    }

    /** Attaches the active UI [LifecycleOwner] and binds the camera if monitoring is started. */
    fun attachLifecycle(owner: LifecycleOwner) {
        lifecycleOwner = owner
        if (started) {
            bindCamera(owner)
        }
    }

    /** Detaches the UI [LifecycleOwner] and unbinds CameraX to avoid leaking Activity references. */
    fun detachLifecycle() {
        unbindCamera()
        lifecycleOwner = null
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
        if (owner != null) {
            bindCamera(owner)
        }
    }

    override fun stop() {
        started = false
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

    private fun bindCamera(owner: LifecycleOwner) {
        _cameraError.value = null
        poseEngine.start { frame ->
            val observation = pipeline.process(frame, latestConfig)
                .copy(timeMs = clock.now())
            _observations.tryEmit(observation)
        }
        cameraController.setSampleIntervalMs(sampleIntervalFor(demoMode))
        cameraController.bind(owner, previewView = null) { error ->
            _cameraError.value = error
            _isActive.value = false
        }
        _isActive.value = true
    }

    private fun unbindCamera() {
        _isActive.value = false
        cameraController.unbind()
        poseEngine.close()
    }

    private fun sampleIntervalFor(demo: Boolean): Long =
        if (demo) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE

    private companion object {
        const val OBSERVATION_BUFFER = 16
    }
}
