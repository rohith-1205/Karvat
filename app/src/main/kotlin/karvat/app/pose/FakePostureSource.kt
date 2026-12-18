package karvat.app.pose

import karvat.core.Config
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.model.Quality
import karvat.core.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Simulated posture source controlled by on-screen test buttons so the full care loop
 * can be verified without lying down in front of the camera.
 */
class FakePostureSource(
    private val clock: Clock,
    initialIntervalMs: Long = Config.SAMPLE_MS_DEMO,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) : PostureSource {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _observations = MutableSharedFlow<PostureObservation>(
        replay = 0,
        extraBufferCapacity = OBSERVATION_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val observations: Flow<PostureObservation> = _observations.asSharedFlow()

    private val _selectedPosture = MutableStateFlow(Posture.SUPINE)
    val selectedPosture: StateFlow<Posture> = _selectedPosture.asStateFlow()

    @Volatile
    private var sampleIntervalMs: Long = initialIntervalMs
    private var emitJob: Job? = null

    fun selectPosture(posture: Posture) {
        _selectedPosture.value = posture
    }

    fun setSampleIntervalMs(intervalMs: Long) {
        sampleIntervalMs = intervalMs.coerceAtLeast(MIN_INTERVAL_MS)
    }

    override fun start() {
        if (emitJob?.isActive == true) return
        emitJob = scope.launch {
            while (isActive) {
                _observations.tryEmit(buildObservation(_selectedPosture.value))
                delay(sampleIntervalMs)
            }
        }
    }

    override fun stop() {
        emitJob?.cancel()
        emitJob = null
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun buildObservation(posture: Posture): PostureObservation {
        val (confidence, quality) = when (posture) {
            Posture.UNCLEAR -> UNCLEAR_CONFIDENCE to Quality.LOW_VISIBILITY
            Posture.NO_PERSON -> 0f to Quality.NO_PERSON
            else -> VALID_CONFIDENCE to Quality.OK
        }
        return PostureObservation(
            timeMs = clock.now(),
            posture = posture,
            confidence = confidence,
            quality = quality,
            inferenceMs = 0,
            backend = BACKEND_FAKE
        )
    }

    companion object {
        const val BACKEND_FAKE = "FAKE"
        private const val OBSERVATION_BUFFER = 16
        private const val VALID_CONFIDENCE = 0.9f
        private const val UNCLEAR_CONFIDENCE = 0.3f
        private const val MIN_INTERVAL_MS = 100L
    }
}
