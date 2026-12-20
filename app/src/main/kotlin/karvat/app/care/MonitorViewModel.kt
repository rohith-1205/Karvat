package karvat.app.care

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import karvat.app.BuildConfig
import karvat.app.camera.CameraConfigStore
import karvat.app.data.AppPreferencesStore
import karvat.app.data.CareEventEntity
import karvat.app.data.InputSourceMode
import karvat.app.data.KarvatRepository
import karvat.app.data.LEGACY_PATIENT_ID
import karvat.app.data.ObservationAggregator
import karvat.app.data.PatientProfile
import karvat.app.data.PersistedEngineState
import karvat.app.data.toPersistedState
import karvat.app.data.toRestoredCareState
import karvat.app.debug.IS_DEBUG_BUILD
import karvat.app.platform.Haptics
import karvat.app.platform.PerfAnalytics
import karvat.app.platform.PerfCsvStore
import karvat.app.platform.PerfMonitor
import karvat.app.platform.PerfSnapshot
import karvat.app.platform.Speaker
import karvat.app.platform.VoiceAvailability
import karvat.app.platform.VoiceLanguage
import karvat.app.pose.CameraPostureSource
import karvat.app.pose.FakePostureSource
import karvat.app.pose.LoadedLrModelState
import karvat.app.pose.ModelSelector
import karvat.app.pose.PostureModelChoice
import karvat.app.pose.PostureModelLoader
import karvat.app.pose.SelectedModel
import karvat.app.ui.InputSourcePolicy
import karvat.app.ui.formatClockTime
import karvat.app.ui.suggestedNextPosture
import karvat.core.Config
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.care.TurnConfirmationMode
import karvat.core.care.FailureKind
import karvat.core.care.ThermalActionKind
import karvat.core.care.ThermalGovernor
import karvat.core.care.ThermalLevel
import androidx.camera.view.PreviewView
import karvat.core.model.CarePlan
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.posture.DisplayPostureSnapshot
import karvat.core.posture.PostureEvaluation
import karvat.core.posture.RuleClassifier
import karvat.core.time.SystemTimeClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/** One completed backend phase in the live camera CPU vs GPU benchmark. */
data class BenchmarkRow(
    val backend: String,
    val p50Ms: Int,
    val p95Ms: Int,
    val samples: Int
)

/** State of the 60 s CPU -> 60 s GPU benchmark triggered from StatsScreen. */
data class BenchmarkState(
    val isRunning: Boolean = false,
    val statusText: String? = null,
    val rows: List<BenchmarkRow> = emptyList(),
    val gpuUnavailableMessage: String? = null
)

/**
 * Owns the active [MonitorSession], enforces [ModelSelector] policy, bridges [CareState] + [CareEvent]
 * to Compose, persists events/summaries/perf_samples to Room, handles failures/thermal throttling,
 * and drives strictly-offline voice ([Speaker]) + vibration ([Haptics]).
 */
class MonitorViewModel(
    appContext: Context,
    private val preferencesStore: AppPreferencesStore,
    private val configStore: CameraConfigStore,
    val repository: KarvatRepository
) : ViewModel() {

    private val appCtx = appContext.applicationContext
    private val clock = SystemTimeClock()
    val loadedModelState: LoadedLrModelState = PostureModelLoader.loadFromAssets(appCtx)
    private val cameraSource = CameraPostureSource(appCtx, configStore, clock)
    private val fakeSource = FakePostureSource(clock)
    private val speaker = Speaker(appCtx)
    private val haptics = Haptics(appCtx)
    private val perfMonitor = PerfMonitor(appCtx)

    private var activeSession: MonitorSession? = null
    private var activeSessionId: String? = null
    private var aggregator: ObservationAggregator? = null
    private var latestCameraConfig: CameraConfig = CameraConfig()

    private var stateForwardJob: Job? = null
    private var eventsForwardJob: Job? = null
    private var eventStreamJob: Job? = null
    private var obsForwardJob: Job? = null
    private var perfLoopJob: Job? = null
    private var thermalResumeJob: Job? = null
    private var benchmarkJob: Job? = null

    private var currentPlan: CarePlan? = null
    private var currentPatientId: String? = null
    private var currentCaregiverName: String? = null
    private var currentSourceMode: InputSourceMode? = null
    private var currentTurnConfirmationMode: TurnConfirmationMode? = null
    private var lastTurnObserveJob: Job? = null
    private var hasRestoredInitialState = false
    private var lastSavedPersistedState: PersistedEngineState? = null
    private var backgroundedSource = false
    private var lastThermalLevel: ThermalLevel = ThermalLevel.UNKNOWN
    private var spokenPermissionMissing = false
    private var spokenThermalHot = false

    private val recentPosturesLock = Any()
    private val recentPostures = ArrayDeque<Pair<Long, Posture>>(MAX_10MIN_SAMPLES)
    private var benchmarkLatencies: MutableList<Int>? = null

    private val _careState = MutableStateFlow(CareState())
    val careState: StateFlow<CareState> = _careState.asStateFlow()

    private val _events = MutableStateFlow<List<CareEvent>>(emptyList())
    val events: StateFlow<List<CareEvent>> = _events.asStateFlow()

    private val _latestObservation = MutableStateFlow<PostureObservation?>(null)
    val latestObservation: StateFlow<PostureObservation?> = _latestObservation.asStateFlow()

    private val _sourceMode = MutableStateFlow(InputSourceMode.CAMERA)
    val sourceMode: StateFlow<InputSourceMode> = _sourceMode.asStateFlow()

    private val _activeProfile = MutableStateFlow<PatientProfile?>(null)
    val activeProfile: StateFlow<PatientProfile?> = _activeProfile.asStateFlow()

    private val _plan = MutableStateFlow<CarePlan?>(null)
    val plan: StateFlow<CarePlan?> = _plan.asStateFlow()

    private val _rotationOrder = MutableStateFlow<List<Posture>>(emptyList())
    val rotationOrder: StateFlow<List<Posture>> = _rotationOrder.asStateFlow()

    private val _voiceLanguage = MutableStateFlow(VoiceLanguage.ENGLISH)
    val voiceLanguage: StateFlow<VoiceLanguage> = _voiceLanguage.asStateFlow()

    private val _forceLrInDebug = MutableStateFlow(false)
    val forceLrInDebug: StateFlow<Boolean> = _forceLrInDebug.asStateFlow()

    private val _preferGpu = MutableStateFlow(false)
    val preferGpu: StateFlow<Boolean> = _preferGpu.asStateFlow()

    private val _gpuBlockedMessage = MutableStateFlow<String?>(null)
    val gpuBlockedMessage: StateFlow<String?> = _gpuBlockedMessage.asStateFlow()

    private val _selectedModel = MutableStateFlow(
        ModelSelector.select(
            loaded = loadedModelState,
            requestedChoice = null,
            forceLrInDebug = false,
            isDebugBuild = IS_DEBUG_BUILD
        )
    )
    val selectedModel: StateFlow<SelectedModel> = _selectedModel.asStateFlow()

    private val _postureModelChoice = MutableStateFlow(_selectedModel.value.choice)
    val postureModelChoice: StateFlow<PostureModelChoice> = _postureModelChoice.asStateFlow()

    private val _lastTurnFromDb = MutableStateFlow<CareEventEntity?>(null)
    val lastTurnFromDb: StateFlow<CareEventEntity?> = _lastTurnFromDb.asStateFlow()

    private val _sessionStartedAtMs = MutableStateFlow(0L)
    val sessionStartedAtMs: StateFlow<Long> = _sessionStartedAtMs.asStateFlow()

    private val _last10MinCounts = MutableStateFlow<Map<Posture, Int>>(emptyMap())
    val last10MinCounts: StateFlow<Map<Posture, Int>> = _last10MinCounts.asStateFlow()

    private val _last10MinUnclearPct = MutableStateFlow(0f)
    val last10MinUnclearPct: StateFlow<Float> = _last10MinUnclearPct.asStateFlow()

    private val _benchmarkState = MutableStateFlow(BenchmarkState())
    val benchmarkState: StateFlow<BenchmarkState> = _benchmarkState.asStateFlow()

    private val _cameraConfig = MutableStateFlow(CameraConfig())
    val cameraConfig: StateFlow<CameraConfig> = _cameraConfig.asStateFlow()

    val isCameraActive: StateFlow<Boolean> = cameraSource.isActive
    val cameraError: StateFlow<String?> = cameraSource.cameraError
    val cameraPermissionMissing: StateFlow<Boolean> = cameraSource.permissionMissing
    val activeBackend: StateFlow<String> = cameraSource.activeBackend
    val requestedBackend: StateFlow<String> = cameraSource.requestedBackend
    val lastGpuError: StateFlow<String?> = cameraSource.lastGpuError
    val previewFrameSize: StateFlow<Pair<Int, Int>> = cameraSource.previewFrameSize
    val latestFrame: StateFlow<PoseFrame?> = cameraSource.latestFrame
    val latestPickedPoseIndex: StateFlow<Int?> = cameraSource.latestPickedPoseIndex
    val latestEvaluation: StateFlow<PostureEvaluation?> = cameraSource.latestEvaluation
    val displayPosture: StateFlow<DisplayPostureSnapshot?> = cameraSource.displayPosture
    val fakeSelectedPosture: StateFlow<Posture> = fakeSource.selectedPosture
    val voiceAvailability: StateFlow<VoiceAvailability> = speaker.availability
    val perfSnapshot: StateFlow<PerfSnapshot> = perfMonitor.snapshot

    init {
        viewModelScope.launch {
            configStore.configFlow.collect {
                latestCameraConfig = it
                _cameraConfig.value = it
            }
        }
        viewModelScope.launch {
            speaker.availability.collect { avail ->
                val sid = activeSessionId
                if (avail.initialized && sid != null) {
                    speaker.logSessionVoice(sid)
                }
            }
        }
        viewModelScope.launch {
            cameraSource.burstActive.collect { active ->
                val sid = activeSessionId ?: return@collect
                if (_sourceMode.value == InputSourceMode.CAMERA) {
                    val sampleMs = cameraSource.currentSampleIntervalMs()
                    perfMonitor.updateRuntimeConfig(
                        backend = cameraSource.backend.value,
                        sampleMs = sampleMs,
                        thermalBanner = perfMonitor.snapshot.value.thermalBanner
                    )
                    repository.insertPerfSample(
                        perfMonitor.captureSampleEntity(sid, clock.now())
                            .copy(patientId = currentPatientId ?: LEGACY_PATIENT_ID)
                    )
                }
            }
        }
        viewModelScope.launch {
            cameraSource.runtimeNotice.collect { (kind, message) ->
                handleCameraRuntimeNotice(kind, message)
            }
        }
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                val safeSourceMode = InputSourcePolicy.effectiveSourceMode(prefs.sourceMode, BuildConfig.DEBUG)
                _plan.value = prefs.carePlan
                _rotationOrder.value = prefs.rotationOrder
                _sourceMode.value = safeSourceMode
                _voiceLanguage.value = prefs.voiceLanguage
                _forceLrInDebug.value = prefs.forceLrInDebug
                _preferGpu.value = prefs.preferGpu
                _gpuBlockedMessage.value = prefs.gpuBlockedMessage
                speaker.setLanguage(prefs.voiceLanguage)
                activeSessionId?.let { speaker.logSessionVoice(it) }

                cameraSource.setGpuPreference(
                    preferGpu = prefs.preferGpu,
                    gpuBlockedMessage = prefs.gpuBlockedMessage
                )

                val resolvedModel = ModelSelector.select(
                    loaded = loadedModelState,
                    requestedChoice = prefs.postureModelChoice,
                    forceLrInDebug = prefs.forceLrInDebug,
                    isDebugBuild = IS_DEBUG_BUILD
                )
                _selectedModel.value = resolvedModel
                _postureModelChoice.value = resolvedModel.choice
                cameraSource.setModelSelection(
                    classifier = resolvedModel.classifier,
                    reportLeftRight = resolvedModel.reportLeftRight
                )

                val loadedPlan = prefs.carePlan
                val resolvedPatientId = prefs.activePatientId ?: LEGACY_PATIENT_ID
                _activeProfile.value = prefs.activeProfile
                currentCaregiverName = prefs.activeProfile?.caregiverName
                if (loadedPlan != null) {
                    syncSession(
                        newPatientId = resolvedPatientId,
                        newPlan = loadedPlan,
                        newSourceMode = safeSourceMode,
                        newTurnConfirmationMode = prefs.turnConfirmationMode,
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

    /** Shares the active CameraPostureSource binding with Home's live camera card. */
    fun attachHomePreview(previewView: PreviewView?) {
        cameraSource.attachPreview(previewView)
    }

    /** Clears PostureStabilizer and display hold directly after any calibration action. */
    fun onCalibrationChanged() {
        cameraSource.onCalibrationChanged()
    }

    fun onCameraPermissionResult(granted: Boolean) {
        if (granted) {
            spokenPermissionMissing = false
            cameraSource.recheckPermissionAndBind()
        }
    }

    /**
     * Stops only the camera source when the app goes to background or the screen locks.
     * NEVER pauses CareEngine, speaker alerts, or haptics so turning reminders still fire.
     */
    fun onAppBackgrounded() {
        val session = activeSession ?: return
        val stateType = session.state.value.type
        if (stateType == CareStateType.SETUP || stateType == CareStateType.PAUSED) return
        if (_sourceMode.value != InputSourceMode.CAMERA) return

        backgroundedSource = true
        flushAggregator()
        session.pauseSourceForBackground(BACKGROUND_VIEW_LOST_REASON)
        if (stateType == CareStateType.CHANGE_DETECTED) {
            // CareEngine stays in CHANGE_DETECTED; still speak the background notice once.
            speaker.speakNotice(BACKGROUND_VOICE_NOTICE)
        }
    }

    /** Rebinds the camera source when returning so VIEW_RESTORED resumes monitoring automatically. */
    fun onAppForegrounded() {
        if (backgroundedSource) {
            backgroundedSource = false
            activeSession?.resumeSourceFromBackground()
        }
        if (_sourceMode.value == InputSourceMode.CAMERA) {
            cameraSource.recheckPermissionAndBind()
        }
    }

    /** Toggles GPU delegate preference in Settings, recreating the pose engine immediately. */
    fun setGpuEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.setPreferGpu(enabled)
        }
        cameraSource.setGpuPreference(
            preferGpu = enabled,
            gpuBlockedMessage = _gpuBlockedMessage.value
        )
    }

    fun selectFakePosture(posture: Posture) {
        fakeSource.selectPosture(posture)
    }

    fun testVoice() {
        speaker.speakTestSample()
    }

    fun deletePatientData(patientId: String) {
        viewModelScope.launch {
            if (currentPatientId == patientId) {
                teardownSession()
                currentPatientId = null
            }
            repository.deletePatientData(patientId)
            preferencesStore.deletePatientProfile(patientId)
        }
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
        backgroundedSource = false
        haptics.stop()
        speaker.stop()
        flushAggregator()
        activeSession?.pause()
    }

    fun resume() {
        backgroundedSource = false
        activeSession?.resume()
    }

    fun refreshStats() {
        perfMonitor.refreshSnapshot(clock.now())
    }

    fun exportPerfCsv(context: Context) {
        viewModelScope.launch {
            val samples = repository.getAllPerfSamples()
            val toWrite = if (samples.isNotEmpty()) {
                samples
            } else {
                val sid = activeSessionId ?: "snapshot"
                listOf(perfMonitor.captureSampleEntity(sid, clock.now()))
            }
            val file = PerfCsvStore.writePerfCsv(context, toWrite, clock.now())
            PerfCsvStore.shareCsv(context, file)
        }
    }

    /** Runs 60 s CPU followed by 60 s GPU on the live camera and records p50/p95/samples. */
    fun startBenchmark() {
        if (benchmarkJob?.isActive == true) return
        if (_sourceMode.value != InputSourceMode.CAMERA) {
            _benchmarkState.value = BenchmarkState(
                isRunning = false,
                statusText = "Switch input source to Camera to benchmark",
                rows = emptyList()
            )
            return
        }

        benchmarkJob = viewModelScope.launch {
            val results = mutableListOf<BenchmarkRow>()
            try {
                cameraSource.switchBackend(useGpu = false)
                _benchmarkState.value = BenchmarkState(
                    isRunning = true,
                    statusText = "Benchmarking CPU (60 s)...",
                    rows = emptyList()
                )
                val cpuRow = collectBenchmarkPhase("CPU")
                results.add(cpuRow)

                val gpuActive = cameraSource.switchBackend(useGpu = true)
                var gpuMessage: String? = null
                if (gpuActive) {
                    _benchmarkState.value = BenchmarkState(
                        isRunning = true,
                        statusText = "Benchmarking GPU (60 s)...",
                        rows = results.toList()
                    )
                    val gpuRow = collectBenchmarkPhase("GPU")
                    results.add(gpuRow)
                } else {
                    val reason = cameraSource.lastGpuError.value
                        ?: "GPU not available on this phone"
                    gpuMessage = reason
                    preferencesStore.recordGpuFailure(reason)
                }

                cameraSource.switchBackend(useGpu = false)
                val summaryMd = buildBenchmarkMarkdown(results, gpuMessage)
                PerfCsvStore.saveBenchmarkSummary(appCtx, summaryMd)

                _benchmarkState.value = BenchmarkState(
                    isRunning = false,
                    statusText = "Benchmark complete",
                    rows = results.toList(),
                    gpuUnavailableMessage = gpuMessage
                )
            } catch (t: Throwable) {
                cameraSource.switchBackend(useGpu = false)
                _benchmarkState.value = BenchmarkState(
                    isRunning = false,
                    statusText = "Benchmark stopped: ${t.message ?: "error"}",
                    rows = results.toList()
                )
            } finally {
                benchmarkLatencies = null
            }
        }
    }

    private suspend fun collectBenchmarkPhase(backendLabel: String): BenchmarkRow {
        val bucket = mutableListOf<Int>()
        benchmarkLatencies = bucket
        delay(Config.BENCHMARK_PHASE_MS)
        val snapshot = bucket.toList()
        benchmarkLatencies = null
        return BenchmarkRow(
            backend = backendLabel,
            p50Ms = PerfAnalytics.percentile(snapshot, 50),
            p95Ms = PerfAnalytics.percentile(snapshot, 95),
            samples = snapshot.size
        )
    }

    private fun buildBenchmarkMarkdown(rows: List<BenchmarkRow>, gpuNote: String?): String = buildString {
        appendLine("| Backend | p50 (ms) | p95 (ms) | Samples |")
        appendLine("| --- | --- | --- | --- |")
        for (row in rows) {
            appendLine("| ${row.backend} | ${row.p50Ms} | ${row.p95Ms} | ${row.samples} |")
        }
        if (gpuNote != null) {
            appendLine()
            appendLine("Note: $gpuNote")
        }
    }

    private fun handleCameraRuntimeNotice(kind: FailureKind, message: String) {
        when (kind) {
            FailureKind.CAMERA_BUSY,
            FailureKind.CAMERA_DISCONNECTED -> {
                activeSession?.onSourceFailure(message)
            }

            FailureKind.CAMERA_PERMISSION_MISSING -> {
                if (!spokenPermissionMissing) {
                    spokenPermissionMissing = true
                    speaker.speakNotice("Camera permission needed")
                }
            }

            FailureKind.GPU_DELEGATE_FAILED -> {
                viewModelScope.launch {
                    preferencesStore.recordGpuFailure(message)
                }
                val sid = activeSessionId
                if (sid != null) {
                    viewModelScope.launch {
                        repository.updateSessionBackend(sid, "CPU")
                    }
                }
                perfMonitor.updateRuntimeConfig(
                    backend = "CPU",
                    sampleMs = cameraSource.currentSampleIntervalMs(),
                    thermalBanner = perfMonitor.snapshot.value.thermalBanner
                )
            }

            FailureKind.THERMAL_SEVERE_PLUS,
            FailureKind.APP_NOT_VISIBLE -> Unit
        }
    }

    private fun syncSession(
        newPatientId: String,
        newPlan: CarePlan,
        newSourceMode: InputSourceMode,
        newTurnConfirmationMode: TurnConfirmationMode,
        persistedOnDisk: PersistedEngineState?
    ) {
        val sampleMs = if (newPlan.demoMode) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE
        cameraSource.setDemoMode(newPlan.demoMode)
        fakeSource.setSampleIntervalMs(sampleMs)

        val patientChanged = currentPatientId != null && currentPatientId != newPatientId
        val prevPlan = currentPlan
        val scheduleChanged = prevPlan == null ||
            prevPlan.intervalMin != newPlan.intervalMin ||
            prevPlan.graceMin != newPlan.graceMin ||
            prevPlan.demoMode != newPlan.demoMode
        val sourceChanged = currentSourceMode != newSourceMode
        val modeChanged = currentTurnConfirmationMode != newTurnConfirmationMode

        // Alias-only edit for the active patient applies immediately without resetting the clock.
        if (!patientChanged && !scheduleChanged && !sourceChanged && !modeChanged && activeSession != null) {
            currentPlan = newPlan
            currentPatientId = newPatientId
            return
        }

        // Save outgoing patient's engine state before switching profiles.
        if (patientChanged) {
            val outgoingId = currentPatientId
            val outgoingState = activeSession?.state?.value?.toPersistedState()
            if (outgoingId != null && outgoingState != null) {
                viewModelScope.launch {
                    preferencesStore.saveEngineStateForPatient(outgoingId, outgoingState)
                }
            }
            cameraSource.onCalibrationChanged()
            lastSavedPersistedState = null
        }

        val initialState = when {
            patientChanged -> persistedOnDisk?.toRestoredCareState(newPlan)
            !hasRestoredInitialState && persistedOnDisk != null -> {
                persistedOnDisk.toRestoredCareState(newPlan)
            }
            !scheduleChanged && (sourceChanged || modeChanged) -> {
                activeSession?.state?.value?.takeIf { it.type != CareStateType.SETUP }
            }
            else -> null
        }
        hasRestoredInitialState = true

        teardownSession()

        currentPatientId = newPatientId
        currentPlan = newPlan
        currentSourceMode = newSourceMode
        currentTurnConfirmationMode = newTurnConfirmationMode
        lastTurnObserveJob?.cancel()
        lastTurnObserveJob = viewModelScope.launch {
            repository.observeLatestResetTurnForPatient(newPatientId).collect {
                _lastTurnFromDb.value = it
            }
        }
        perfMonitor.resetSession()
        synchronized(recentPosturesLock) {
            recentPostures.clear()
        }
        _last10MinCounts.value = emptyMap()
        _last10MinUnclearPct.value = 0f

        val sessionId = UUID.randomUUID().toString()
        activeSessionId = sessionId
        val startedAt = clock.now()
        _sessionStartedAtMs.value = startedAt
        speaker.logSessionVoice(sessionId)

        val sessionAggregator = ObservationAggregator(sessionId, newPatientId)
        aggregator = sessionAggregator

        val backendLabel = if (newSourceMode == InputSourceMode.FAKE) {
            FakePostureSource.BACKEND_FAKE
        } else {
            cameraSource.backend.value
        }
        perfMonitor.updateRuntimeConfig(
            backend = backendLabel,
            sampleMs = if (newSourceMode == InputSourceMode.CAMERA) {
                cameraSource.currentSampleIntervalMs()
            } else {
                sampleMs
            },
            thermalBanner = null
        )

        viewModelScope.launch {
            repository.startSession(
                sessionId = sessionId,
                startedAt = startedAt,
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
            initialState = initialState,
            turnConfirmationMode = newTurnConfirmationMode
        )
        activeSession = session

        stateForwardJob = viewModelScope.launch {
            session.state.collect { newState ->
                _careState.value = newState
                cameraSource.updateCareStateForDisplay(newState.type, newState.currentPosture)
                if (newState.alertLevel < 3) {
                    haptics.stop()
                }
                val persisted = newState.toPersistedState()
                if (persisted != lastSavedPersistedState) {
                    lastSavedPersistedState = persisted
                    preferencesStore.saveEngineStateForPatient(newPatientId, persisted)
                }
            }
        }
        eventsForwardJob = viewModelScope.launch {
            session.events.collect { _events.value = it }
        }
        eventStreamJob = viewModelScope.launch {
            session.eventStream.collect { event ->
                val activePlanNow = currentPlan ?: newPlan
                handleCareEvent(sessionId, newPatientId, activePlanNow, event, session.state.value)
            }
        }
        obsForwardJob = viewModelScope.launch {
            session.latestObservation.collect { observation ->
                _latestObservation.value = observation
                if (observation != null) {
                    perfMonitor.recordInference(observation.inferenceMs, observation.backend, observation.timeMs)
                    benchmarkLatencies?.add(observation.inferenceMs)
                    record10MinPosture(observation)
                    val completedMinute = sessionAggregator.add(observation)
                    if (completedMinute != null) {
                        repository.upsertObservationMinute(completedMinute)
                    }
                }
            }
        }

        startPerfAndThermalLoop(sessionId, newPlan, newSourceMode)
        session.startSession()
    }

    private fun startPerfAndThermalLoop(
        sessionId: String,
        plan: CarePlan,
        mode: InputSourceMode
    ) {
        perfLoopJob?.cancel()
        perfLoopJob = viewModelScope.launch {
            evaluateThermalAndRecordSample(sessionId, plan, mode, forceInsert = false)
            while (isActive) {
                delay(Config.PERF_SAMPLE_INTERVAL_MS)
                evaluateThermalAndRecordSample(sessionId, plan, mode, forceInsert = true)
            }
        }
    }

    private suspend fun evaluateThermalAndRecordSample(
        sessionId: String,
        plan: CarePlan,
        mode: InputSourceMode,
        forceInsert: Boolean
    ) {
        val telemetry = perfMonitor.readDeviceTelemetry()
        val thermalChanged = lastThermalLevel != ThermalLevel.UNKNOWN &&
            telemetry.thermalLevel != lastThermalLevel
        lastThermalLevel = telemetry.thermalLevel

        val baseSampleMs = if (plan.demoMode) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE
        val decision = ThermalGovernor.evaluate(telemetry.thermalLevel, baseSampleMs)

        if (mode == InputSourceMode.CAMERA) {
            when (decision.action) {
                ThermalActionKind.NORMAL_INTERVAL -> {
                    spokenThermalHot = false
                    cameraSource.setThermalMultiplier(1)
                    cameraSource.setThermalPaused(false)
                }

                ThermalActionKind.DOUBLE_INTERVAL -> {
                    spokenThermalHot = false
                    cameraSource.setThermalMultiplier(2)
                    cameraSource.setThermalPaused(false)
                }

                ThermalActionKind.PAUSE_INFERENCE -> {
                    cameraSource.setThermalPaused(true)
                    activeSession?.onSourceFailure(decision.statusMessage ?: "Paused: phone hot")
                    if (!spokenThermalHot) {
                        spokenThermalHot = true
                        speaker.speakNotice("Monitoring paused. Phone is hot.")
                    }
                    scheduleThermalResume(sessionId, plan, mode)
                }
            }
        }

        val activeBackendLabel = if (mode == InputSourceMode.CAMERA) {
            cameraSource.backend.value
        } else {
            FakePostureSource.BACKEND_FAKE
        }
        perfMonitor.updateRuntimeConfig(
            backend = activeBackendLabel,
            sampleMs = decision.sampleIntervalMs,
            thermalBanner = decision.statusMessage
        )

        if (forceInsert || thermalChanged) {
            val activePid = currentPatientId ?: LEGACY_PATIENT_ID
            val sample = perfMonitor.captureSampleEntity(sessionId, clock.now()).copy(patientId = activePid)
            repository.insertPerfSample(sample)
        } else {
            perfMonitor.refreshSnapshot(clock.now())
        }
    }

    private fun scheduleThermalResume(
        sessionId: String,
        plan: CarePlan,
        mode: InputSourceMode
    ) {
        if (thermalResumeJob?.isActive == true) return
        thermalResumeJob = viewModelScope.launch {
            delay(Config.THERMAL_SEVERE_PAUSE_MS)
            thermalResumeJob = null
            if (activeSessionId == sessionId && mode == InputSourceMode.CAMERA) {
                val nowTelemetry = perfMonitor.readDeviceTelemetry()
                val baseMs = if (plan.demoMode) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE
                val next = ThermalGovernor.evaluate(nowTelemetry.thermalLevel, baseMs)
                if (next.action != ThermalActionKind.PAUSE_INFERENCE) {
                    spokenThermalHot = false
                    cameraSource.setThermalPaused(false)
                    evaluateThermalAndRecordSample(sessionId, plan, mode, forceInsert = true)
                } else {
                    scheduleThermalResume(sessionId, plan, mode)
                }
            }
        }
    }

    private fun record10MinPosture(observation: PostureObservation) {
        val cutoff = observation.timeMs - TEN_MINUTES_MS
        val counts = LinkedHashMap<Posture, Int>()
        var total = 0
        var unclear = 0
        synchronized(recentPosturesLock) {
            if (recentPostures.size >= MAX_10MIN_SAMPLES) {
                recentPostures.removeFirst()
            }
            recentPostures.addLast(observation.timeMs to observation.posture)
            while (recentPostures.isNotEmpty() && recentPostures.first().first < cutoff) {
                recentPostures.removeFirst()
            }
            for ((_, posture) in recentPostures) {
                counts[posture] = (counts[posture] ?: 0) + 1
                total++
                if (!posture.isValid) unclear++
            }
        }
        _last10MinCounts.value = counts
        _last10MinUnclearPct.value = if (total > 0) (unclear * 100f) / total else 0f
    }

    private fun handleCareEvent(
        sessionId: String,
        patientId: String,
        activePlan: CarePlan,
        event: CareEvent,
        stateSnapshot: CareState
    ) {
        viewModelScope.launch {
            repository.recordCareEvent(
                sessionId = sessionId,
                event = event,
                currentState = stateSnapshot,
                patientId = patientId,
                caregiverName = currentCaregiverName
            )
        }

        when (event) {
            is CareEvent.AlertFired -> haptics.vibrateAlert(event.level)
            is CareEvent.ChangeDetected -> haptics.vibrateChangeDetected()
            is CareEvent.TurnRecorded,
            is CareEvent.ViewLost,
            is CareEvent.Snoozed,
            is CareEvent.ViewRestored,
            is CareEvent.Paused,
            is CareEvent.Resumed,
            is CareEvent.TurnSeen,
            is CareEvent.TurnCancelled -> Unit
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
        perfLoopJob?.cancel()
        perfLoopJob = null
        thermalResumeJob?.cancel()
        thermalResumeJob = null
        benchmarkJob?.cancel()
        benchmarkJob = null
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

    private companion object {
        const val TEN_MINUTES_MS = 10 * 60_000L
        const val MAX_10MIN_SAMPLES = 2_000
        const val BACKGROUND_VIEW_LOST_REASON = "Camera off: app not visible"
        const val BACKGROUND_VOICE_NOTICE = "Camera paused. Keep Karvat open to keep watching."
    }
}
