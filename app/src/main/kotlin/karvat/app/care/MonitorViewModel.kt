package karvat.app.care

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import karvat.app.camera.CameraConfigStore
import karvat.app.data.AppPreferencesStore
import karvat.app.data.InputSourceMode
import karvat.app.pose.CameraPostureSource
import karvat.app.pose.FakePostureSource
import karvat.core.Config
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.time.SystemTimeClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the active [MonitorSession], switches between [CameraPostureSource] and [FakePostureSource],
 * and bridges [CareState] + in-memory [CareEvent] history to Compose.
 */
class MonitorViewModel(
    appContext: Context,
    private val preferencesStore: AppPreferencesStore,
    configStore: CameraConfigStore
) : ViewModel() {

    private val clock = SystemTimeClock()
    private val cameraSource = CameraPostureSource(appContext, configStore, clock)
    private val fakeSource = FakePostureSource(clock)

    private var activeSession: MonitorSession? = null
    private var stateForwardJob: Job? = null
    private var eventsForwardJob: Job? = null
    private var obsForwardJob: Job? = null
    private var currentPlan: CarePlan? = null
    private var currentSourceMode: InputSourceMode? = null

    private val _careState = MutableStateFlow(CareState())
    val careState: StateFlow<CareState> = _careState.asStateFlow()

    private val _events = MutableStateFlow<List<CareEvent>>(emptyList())
    val events: StateFlow<List<CareEvent>> = _events.asStateFlow()

    private val _latestObservation = MutableStateFlow<PostureObservation?>(null)
    val latestObservation: StateFlow<PostureObservation?> = _latestObservation.asStateFlow()

    private val _sourceMode = MutableStateFlow(InputSourceMode.CAMERA)
    val sourceMode: StateFlow<InputSourceMode> = _sourceMode.asStateFlow()

    private val _plan = MutableStateFlow<CarePlan?>(null)
    val plan: StateFlow<CarePlan?> = _plan.asStateFlow()

    private val _rotationOrder = MutableStateFlow<List<Posture>>(emptyList())
    val rotationOrder: StateFlow<List<Posture>> = _rotationOrder.asStateFlow()

    val isCameraActive: StateFlow<Boolean> = cameraSource.isActive
    val cameraError: StateFlow<String?> = cameraSource.cameraError
    val fakeSelectedPosture: StateFlow<Posture> = fakeSource.selectedPosture

    init {
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                _plan.value = prefs.carePlan
                _rotationOrder.value = prefs.rotationOrder
                _sourceMode.value = prefs.sourceMode

                val loadedPlan = prefs.carePlan
                if (loadedPlan != null) {
                    syncSession(loadedPlan, prefs.sourceMode)
                } else {
                    teardownSession()
                }
            }
        }
    }

    fun attachCameraLifecycle(owner: LifecycleOwner) {
        cameraSource.attachLifecycle(owner)
    }

    fun detachCameraLifecycle() {
        cameraSource.detachLifecycle()
    }

    fun selectFakePosture(posture: Posture) {
        fakeSource.selectPosture(posture)
    }

    fun confirm(side: Posture? = null) {
        activeSession?.confirm(side)
    }

    fun reject() {
        activeSession?.reject()
    }

    fun manualTurn(side: Posture) {
        activeSession?.manualTurn(side)
    }

    fun snooze(minutes: Int) {
        activeSession?.snooze(minutes)
    }

    fun pause() {
        activeSession?.pause()
    }

    fun resume() {
        activeSession?.resume()
    }

    private fun syncSession(newPlan: CarePlan, newSourceMode: InputSourceMode) {
        val sampleMs = if (newPlan.demoMode) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE
        cameraSource.setDemoMode(newPlan.demoMode)
        fakeSource.setSampleIntervalMs(sampleMs)

        val planChanged = currentPlan != newPlan
        val sourceChanged = currentSourceMode != newSourceMode
        if (!planChanged && !sourceChanged && activeSession != null) {
            return
        }

        // Keep the turning clock intact if only the input source (Camera <-> Fake) changed.
        val preservedState = if (!planChanged && sourceChanged) {
            activeSession?.state?.value?.takeIf { it.type != CareStateType.SETUP }
        } else {
            null
        }

        teardownSession()

        currentPlan = newPlan
        currentSourceMode = newSourceMode

        val source = when (newSourceMode) {
            InputSourceMode.CAMERA -> cameraSource
            InputSourceMode.FAKE -> fakeSource
        }

        val session = MonitorSession(
            clock = clock,
            plan = newPlan,
            source = source,
            scope = viewModelScope,
            initialState = preservedState
        )
        activeSession = session

        stateForwardJob = viewModelScope.launch {
            session.state.collect { _careState.value = it }
        }
        eventsForwardJob = viewModelScope.launch {
            session.events.collect { _events.value = it }
        }
        obsForwardJob = viewModelScope.launch {
            session.latestObservation.collect { _latestObservation.value = it }
        }
        session.startSession()
    }

    private fun teardownSession() {
        stateForwardJob?.cancel()
        eventsForwardJob?.cancel()
        obsForwardJob?.cancel()
        stateForwardJob = null
        eventsForwardJob = null
        obsForwardJob = null
        activeSession?.stopSession()
        activeSession = null
    }

    override fun onCleared() {
        teardownSession()
        cameraSource.release()
        fakeSource.release()
        super.onCleared()
    }

    class Factory(
        private val appContext: Context,
        private val preferencesStore: AppPreferencesStore,
        private val configStore: CameraConfigStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MonitorViewModel(appContext, preferencesStore, configStore) as T
        }
    }
}
