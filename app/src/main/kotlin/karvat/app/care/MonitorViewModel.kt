package karvat.app.care

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import karvat.app.camera.CameraConfigStore
import karvat.app.data.AppPreferencesStore
import karvat.app.data.CareEventEntity
import karvat.app.data.InputSourceMode
import karvat.app.data.KarvatRepository
import karvat.app.data.ObservationAggregator
import karvat.app.data.PersistedEngineState
import karvat.app.data.toPersistedState
import karvat.app.data.toRestoredCareState
import karvat.app.platform.Haptics
import karvat.app.platform.Speaker
import karvat.app.platform.VoiceAvailability
import karvat.app.platform.VoiceLanguage
import karvat.app.pose.CameraPostureSource
import karvat.app.pose.FakePostureSource
import karvat.app.pose.LoadedLrModelState
import karvat.app.pose.PostureModelChoice
import karvat.app.pose.PostureModelLoader
import karvat.app.ui.formatClockTime
import karvat.app.ui.suggestedNextPosture
import karvat.core.Config
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.time.SystemTimeClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Owns the active [MonitorSession], bridges [CareState] + [CareEvent] to Compose,
 * persists events and per-minute summaries to Room on Dispatchers.IO, restores engine
 * deadlines across restarts, and drives voice ([Speaker]) + vibration ([Haptics]).
 */
class MonitorViewModel(
    appContext: Context,
    private val preferencesStore: AppPreferencesStore,
    private val configStore: CameraConfigStore,
    val repository: KarvatRepository
) : ViewModel() {

    private val clock = SystemTimeClock()
    val loadedModelState: LoadedLrModelState = PostureModelLoader.loadFromAssets(appContext)
    private val cameraSource = CameraPostureSource(appContext, configStore, clock)
    private val fakeSource = FakePostureSource(clock)
    private val speaker = Speaker(appContext)
    private val haptics = Haptics(appContext)

    private var activeSession: MonitorSession? = null
    private var activeSessionId: String? = null
    private var aggregator: ObservationAggregator? = null
    private var latestCameraConfig: CameraConfig = CameraConfig()

    private var stateForwardJob: Job? = null
    private var eventsForwardJob: Job? = null
    private var eventStreamJob: Job? = null
    private var obsForwardJob: Job? = null

    private var currentPlan: CarePlan? = null
    private var currentSourceMode: InputSourceMode? = null
    private var hasRestoredInitialState = false
    private var lastSavedPersistedState: PersistedEngineState? = null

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

    private val _voiceLanguage = MutableStateFlow(VoiceLanguage.ENGLISH)
    val voiceLanguage: StateFlow<VoiceLanguage> = _voiceLanguage.asStateFlow()

    private val _postureModelChoice = MutableStateFlow(loadedModelState.defaultChoice)
    val postureModelChoice: StateFlow<PostureModelChoice> = _postureModelChoice.asStateFlow()

    private val _lastTurnFromDb = MutableStateFlow<CareEventEntity?>(null)
    val lastTurnFromDb: StateFlow<CareEventEntity?> = _lastTurnFromDb.asStateFlow()

    val isCameraActive: StateFlow<Boolean> = cameraSource.isActive
    val cameraError: StateFlow<String?> = cameraSource.cameraError
    val fakeSelectedPosture: StateFlow<Posture> = fakeSource.selectedPosture
    val voiceAvailability: StateFlow<VoiceAvailability> = speaker.availability

    init {
        viewModelScope.launch {
            configStore.configFlow.collect { latestCameraConfig = it }
        }
        viewModelScope.launch {
            repository.observeLatestResetTurn().collect { _lastTurnFromDb.value = it }
        }
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                _plan.value = prefs.carePlan
                _rotationOrder.value = prefs.rotationOrder
                _sourceMode.value = prefs.sourceMode
                _voiceLanguage.value = prefs.voiceLanguage
                speaker.setLanguage(prefs.voiceLanguage)

                val requestedModel = prefs.postureModelChoice ?: loadedModelState.defaultChoice
                val effectiveModel = if (requestedModel == PostureModelChoice.LR_V1 && loadedModelState.model == null) {
                    PostureModelChoice.RULES_V0
                } else {
                    requestedModel
                }
                _postureModelChoice.value = effectiveModel
                cameraSource.setClassifier(
                    PostureModelLoader.classifierFor(effectiveModel, loadedModelState)
                )

                val loadedPlan = prefs.carePlan
                if (loadedPlan != null) {
                    syncSession(
                        newPlan = loadedPlan,
                        newSourceMode = prefs.sourceMode,
                        persistedOnDisk = prefs.persistedEngineState
                    )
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
        haptics.stop()
        activeSession?.confirm(side)
    }

    fun reject() {
        activeSession?.reject()
    }

    fun manualTurn(side: Posture) {
        haptics.stop()
        activeSession?.manualTurn(side)
    }

    fun snooze(minutes: Int) {
        haptics.stop()
        activeSession?.snooze(minutes)
    }

    fun pause() {
        haptics.stop()
        speaker.stop()
        flushAggregator()
        activeSession?.pause()
    }

    fun resume() {
        activeSession?.resume()
    }

    private fun syncSession(
        newPlan: CarePlan,
        newSourceMode: InputSourceMode,
        persistedOnDisk: PersistedEngineState?
    ) {
        val sampleMs = if (newPlan.demoMode) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE
        cameraSource.setDemoMode(newPlan.demoMode)
        fakeSource.setSampleIntervalMs(sampleMs)

        val planChanged = currentPlan != newPlan
        val sourceChanged = currentSourceMode != newSourceMode
        if (!planChanged && !sourceChanged && activeSession != null) {
            return
        }

        val initialState = when {
            !hasRestoredInitialState && persistedOnDisk != null -> {
                persistedOnDisk.toRestoredCareState(newPlan)
            }
            !planChanged && sourceChanged -> {
                activeSession?.state?.value?.takeIf { it.type != CareStateType.SETUP }
            }
            else -> null
        }
        hasRestoredInitialState = true

        teardownSession()

        currentPlan = newPlan
        currentSourceMode = newSourceMode

        val sessionId = UUID.randomUUID().toString()
        activeSessionId = sessionId
        val sessionAggregator = ObservationAggregator(sessionId)
        aggregator = sessionAggregator

        val backendLabel = if (newSourceMode == InputSourceMode.FAKE) {
            FakePostureSource.BACKEND_FAKE
        } else {
            "CPU"
        }
        viewModelScope.launch {
            repository.startSession(
                sessionId = sessionId,
                startedAt = clock.now(),
                cameraConfig = latestCameraConfig,
                poseBackend = backendLabel,
                demoMode = newPlan.demoMode
            )
        }

        val source = when (newSourceMode) {
            InputSourceMode.CAMERA -> cameraSource
            InputSourceMode.FAKE -> fakeSource
        }

        val session = MonitorSession(
            clock = clock,
            plan = newPlan,
            source = source,
            scope = viewModelScope,
            initialState = initialState
        )
        activeSession = session

        stateForwardJob = viewModelScope.launch {
            session.state.collect { newState ->
                _careState.value = newState
                if (newState.alertLevel < 3) {
                    haptics.stop()
                }
                val persisted = newState.toPersistedState()
                if (persisted != lastSavedPersistedState) {
                    lastSavedPersistedState = persisted
                    preferencesStore.saveEngineState(persisted)
                }
            }
        }
        eventsForwardJob = viewModelScope.launch {
            session.events.collect { _events.value = it }
        }
        eventStreamJob = viewModelScope.launch {
            session.eventStream.collect { event ->
                handleCareEvent(sessionId, newPlan, event, session.state.value)
            }
        }
        obsForwardJob = viewModelScope.launch {
            session.latestObservation.collect { observation ->
                _latestObservation.value = observation
                if (observation != null) {
                    val completedMinute = sessionAggregator.add(observation)
                    if (completedMinute != null) {
                        repository.upsertObservationMinute(completedMinute)
                    }
                }
            }
        }
        session.startSession()
    }

    private fun handleCareEvent(
        sessionId: String,
        activePlan: CarePlan,
        event: CareEvent,
        stateSnapshot: CareState
    ) {
        viewModelScope.launch {
            repository.recordCareEvent(sessionId, event, stateSnapshot)
        }

        when (event) {
            is CareEvent.AlertFired -> haptics.vibrateAlert(event.level)
            is CareEvent.ChangeDetected -> haptics.vibrateChangeDetected()
            is CareEvent.TurnRecorded,
            is CareEvent.ViewLost,
            is CareEvent.Snoozed,
            is CareEvent.ViewRestored,
            is CareEvent.Paused,
            is CareEvent.Resumed -> Unit
        }

        val nextSuggested = suggestedNextPosture(stateSnapshot.currentPosture, _rotationOrder.value)
        speaker.speakCareEvent(
            event = event,
            patientAlias = activePlan.patientAlias,
            nextSuggestedSide = nextSuggested,
            nextDueAtMs = stateSnapshot.dueAt,
            formatTime = ::formatClockTime
        )
    }

    private fun flushAggregator() {
        val completed = aggregator?.flush() ?: return
        viewModelScope.launch {
            repository.upsertObservationMinute(completed)
        }
    }

    private fun teardownSession() {
        val oldSessionId = activeSessionId
        val completedMinute = aggregator?.flush()
        if (completedMinute != null) {
            viewModelScope.launch {
                repository.upsertObservationMinute(completedMinute)
            }
        }
        if (oldSessionId != null) {
            viewModelScope.launch {
                repository.endSession(oldSessionId, clock.now())
            }
        }
        stateForwardJob?.cancel()
        eventsForwardJob?.cancel()
        eventStreamJob?.cancel()
        obsForwardJob?.cancel()
        stateForwardJob = null
        eventsForwardJob = null
        eventStreamJob = null
        obsForwardJob = null
        activeSession?.stopSession()
        activeSession = null
        activeSessionId = null
        aggregator = null
    }

    override fun onCleared() {
        haptics.stop()
        speaker.release()
        teardownSession()
        cameraSource.release()
        fakeSource.release()
        super.onCleared()
    }

    class Factory(
        private val appContext: Context,
        private val preferencesStore: AppPreferencesStore,
        private val configStore: CameraConfigStore,
        private val repository: KarvatRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MonitorViewModel(appContext, preferencesStore, configStore, repository) as T
        }
    }
}
