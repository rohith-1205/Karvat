package karvat.app.care

import karvat.app.pose.PostureSource
import karvat.core.care.CareEngine
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.care.TurnConfirmationMode
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates one active [PostureSource] with a single [CareEngine] instance.
 * [CareEngine] owns the turning clock, Debouncer, and UnclearTracker; this session
 * serializes calls across the observation dispatcher, 1 Hz ticker, and UI actions.
 */
class MonitorSession(
    clock: Clock,
    plan: CarePlan,
    private val source: PostureSource,
    private val scope: CoroutineScope,
    private val observationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val tickIntervalMs: Long = DEFAULT_TICK_MS,
    private val autoTick: Boolean = true,
    initialState: CareState? = null,
    turnConfirmationMode: TurnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER
) {
    private val engine = CareEngine(
        clock = clock,
        plan = plan,
        initialState = initialState,
        turnConfirmationMode = turnConfirmationMode
    )
    private val engineLock = Any()

    val state: StateFlow<CareState> = engine.state

    private val _events = MutableStateFlow<List<CareEvent>>(emptyList())
    val events: StateFlow<List<CareEvent>> = _events.asStateFlow()

    private val _eventStream = MutableSharedFlow<CareEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val eventStream: SharedFlow<CareEvent> = _eventStream.asSharedFlow()

    private val _latestObservation = MutableStateFlow<PostureObservation?>(null)
    val latestObservation: StateFlow<PostureObservation?> = _latestObservation.asStateFlow()

    private var eventJob: Job? = null
    private var observationJob: Job? = null
    private var tickJob: Job? = null

    fun startSession() {
        if (eventJob == null) {
            eventJob = scope.launch(context = Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                engine.events.collect { event ->
                    _events.value = _events.value + event
                    _eventStream.tryEmit(event)
                }
            }
        }
        if (observationJob == null) {
            observationJob = scope.launch(observationDispatcher) {
                source.observations.collect { observation ->
                    _latestObservation.value = observation
                    synchronized(engineLock) {
                        // Start monitoring automatically on the first valid posture frame.
                        if (engine.state.value.type == CareStateType.SETUP && observation.posture.isValid) {
                            engine.start(observation.posture)
                        }
                        engine.onObservation(observation)
                    }
                }
            }
        }
        if (autoTick && tickJob == null) {
            tickJob = scope.launch(observationDispatcher) {
                while (isActive) {
                    delay(tickIntervalMs)
                    tick()
                }
            }
        }
        if (state.value.type != CareStateType.PAUSED) {
            source.start()
        }
    }

    fun tick() {
        synchronized(engineLock) {
            engine.onTick()
        }
    }

    fun start(initialPosture: Posture) {
        synchronized(engineLock) {
            engine.start(initialPosture)
        }
    }

    fun confirm(side: Posture? = null) {
        synchronized(engineLock) {
            engine.confirm(side)
        }
    }

    fun reject() {
        synchronized(engineLock) {
            engine.reject()
        }
    }

    fun manualTurn(side: Posture) {
        synchronized(engineLock) {
            if (engine.state.value.type == CareStateType.SETUP) {
                engine.start(side)
            } else {
                engine.manualTurn(side)
            }
        }
    }

    fun snooze(minutes: Int): Boolean =
        synchronized(engineLock) {
            engine.snooze(minutes)
        }

    fun snoozeForMs(durationMs: Long): Boolean =
        synchronized(engineLock) {
            engine.snoozeForMs(durationMs)
        }

    fun cancelSnooze(): Boolean =
        synchronized(engineLock) {
            engine.cancelSnooze()
        }

    fun clearSnooze() {
        synchronized(engineLock) {
            engine.clearSnooze()
        }
    }

    fun onSourceFailure(reason: String) {
        synchronized(engineLock) {
            engine.onSourceFailure(reason)
        }
    }

    /**
     * Stops only the camera source when the app goes to background or the screen locks,
     * transitioning the engine to VIEW_LOST so the turning clock and alerts keep running.
     */
    fun pauseSourceForBackground(reason: String) {
        source.stop()
        synchronized(engineLock) {
            engine.onSourceFailure(reason)
        }
    }

    /** Restarts the observation source on return from background so VIEW_RESTORED recovers automatically. */
    fun resumeSourceFromBackground() {
        if (state.value.type != CareStateType.PAUSED) {
            source.start()
        }
    }

    @JvmOverloads
    fun pause(reason: String? = null) {
        source.stop()
        synchronized(engineLock) {
            engine.pause(reason)
        }
    }

    fun resume() {
        synchronized(engineLock) {
            engine.resume()
        }
        source.start()
    }

    fun stopSession() {
        tickJob?.cancel()
        tickJob = null
        observationJob?.cancel()
        observationJob = null
        eventJob?.cancel()
        eventJob = null
        source.stop()
    }

    companion object {
        const val DEFAULT_TICK_MS = 1_000L
    }
}
