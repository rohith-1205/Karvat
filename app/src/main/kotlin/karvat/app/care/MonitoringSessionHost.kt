package karvat.app.care

import android.content.Context
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import karvat.app.BuildConfig
import karvat.app.camera.CameraConfigStore
import karvat.app.camera.LuminanceStats
import karvat.app.data.AppPreferencesStore
import karvat.app.data.CareEventEntity
import karvat.app.data.InputSourceMode
import karvat.app.data.KarvatDb
import karvat.app.data.KarvatRepository
import karvat.app.data.LEGACY_PATIENT_ID
import karvat.app.data.ObservationAggregator
import karvat.app.data.PatientProfile
import karvat.app.data.PersistedEngineState
import karvat.app.data.toPersistedState
import karvat.app.data.toRestoredCareState
import karvat.app.debug.IS_DEBUG_BUILD
import karvat.app.platform.Haptics
import karvat.app.platform.MotionMonitor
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
import karvat.app.service.MonitoringNotifications
import karvat.app.ui.InputSourcePolicy
import karvat.app.ui.formatClockTime
import karvat.app.ui.suggestedNextPosture
import karvat.core.Config
import karvat.core.care.ActiveProblem
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.care.FailureKind
import karvat.core.care.ProblemConfig
import karvat.core.care.ProblemEvent
import karvat.core.care.ProblemMonitor
import karvat.core.care.ThermalActionKind
import karvat.core.care.ThermalGovernor
import karvat.core.care.ThermalLevel
import karvat.core.care.TurnConfirmationMode
import karvat.core.model.CarePlan
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.posture.DisplayPostureSnapshot
import karvat.core.posture.PostureEvaluation
import karvat.core.time.SystemTimeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * App-scoped owner of the single active monitoring session:
 * CameraX source, CareEngine, alert loop, Speaker, Haptics, sensors, ProblemMonitor, and Room writes.
 *
 * WHY: Both MonitoringService (foreground camera service + notification actions) and the Compose UI
 * (via MonitorViewModel) talk to this single host so there is always one CareEngine and one
 * CameraX binding, even when the caregiver switches apps or locks the screen.
 */
class MonitoringSessionHost private constructor(appContext: Context) {

    private val appCtx = appContext.applicationContext
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val preferencesStore = AppPreferencesStore(appCtx)
    val configStore = CameraConfigStore(appCtx)
    val repository = KarvatRepository(KarvatDb.getInstance(appCtx))

    private val clock = SystemTimeClock()
    val loadedModelState: LoadedLrModelState = PostureModelLoader.loadFromAssets(appCtx)
    private val cameraSource = CameraPostureSource(appCtx, configStore, clock)
    private val fakeSource = FakePostureSource(clock)
    private val speaker = Speaker(appCtx)
    private val haptics = Haptics(appCtx)
    private val perfMonitor = PerfMonitor(appCtx)
    private val motionMonitor = MotionMonitor(appCtx) { reading ->
        val events = synchronized(problemLock) {
            problemMonitor.onMotionSample(
                significantMotion = reading.significantMotion,
                linearAccelVariance = reading.linearAccelVariance,
                gravity = reading.gravity,
                atMs = reading.atMs
            )
        }
        processProblemEvents(events)
    }

    private val problemLock = Any()
    private var problemMonitor = ProblemMonitor(demoMode = false)

    @Volatile
    private var notifications: MonitoringNotifications? = null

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
    private var lastTurnObserveJob: Job? = null

    private var currentPlan: CarePlan? = null
    private var currentPatientId: String? = null
    private var currentCaregiverName: String? = null
    private var currentSourceMode: InputSourceMode? = null
    private var currentTurnConfirmationMode: TurnConfirmationMode? = null
    private var muteNonCriticalProblemVoice = false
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

    private val _activeProblems = MutableStateFlow<List<ActiveProblem>>(emptyList())
    val activeProblems: StateFlow<List<ActiveProblem>> = _activeProblems.asStateFlow()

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
        cameraSource.onFrameDiagnostics = { luma: LuminanceStats?, eval: PostureEvaluation, atMs: Long ->
            if (luma != null) {
                val events = synchronized(problemLock) {
                    problemMonitor.onFrameStats(
                        meanLuma = luma.mean,
                        stdLuma = luma.std,
                        hasAnyPerson = eval.anyPersonDetected,
                        patientInBed = eval.pickedPose != null,
                        torsoCenter = eval.torsoCenter,
                        atMs = atMs
                    )
                }
                processProblemEvents(events)
            }
        }

        hostScope.launch {
            configStore.configFlow.collect {
                latestCameraConfig = it
                _cameraConfig.value = it
                val events = synchronized(problemLock) {
                    problemMonitor.onCalibrationSaved(
                        gravity = it.calibGravity,
                        torsoCenter = it.calibTorsoCenter,
                        atMs = clock.now()
                    )
                }
                processProblemEvents(events)
            }
        }
        hostScope.launch {
            speaker.availability.collect { avail ->
                val sid = activeSessionId
                if (avail.initialized && sid != null) {
                    speaker.logSessionVoice(sid)
                }
            }
        }
        hostScope.launch {
            cameraSource.burstActive.collect {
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
        hostScope.launch {
            cameraSource.runtimeNotice.collect { (kind, message) ->
                handleCameraRuntimeNotice(kind, message)
            }
        }
        hostScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                val safeSourceMode = InputSourcePolicy.effectiveSourceMode(prefs.sourceMode, BuildConfig.DEBUG)
                _plan.value = prefs.carePlan
                _rotationOrder.value = prefs.rotationOrder
                _sourceMode.value = safeSourceMode
                _voiceLanguage.value = prefs.voiceLanguage
                _forceLrInDebug.value = prefs.forceLrInDebug
                _preferGpu.value = prefs.preferGpu
                _gpuBlockedMessage.value = prefs.gpuBlockedMessage
                muteNonCriticalProblemVoice = prefs.muteNonCriticalProblemVoice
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

    fun attachNotifications(notif: MonitoringNotifications?) {
        notifications = notif
    }

    fun attachServiceLifecycle(owner: LifecycleOwner) {
        cameraSource.attachLifecycle(owner)
    }

    fun detachServiceLifecycle() {
        cameraSource.detachLifecycle()
    }

    fun attachHomePreview(previewView: PreviewView?) {
        cameraSource.attachPreview(previewView)
    }

    fun startMotionMonitoring() {
        motionMonitor.start()
    }

    fun stopMotionMonitoring() {
        motionMonitor.stop()
    }

    fun onCalibrationChanged() {
        cameraSource.onCalibrationChanged()
        activeSession?.clearSnooze()
        val events = synchronized(problemLock) {
            problemMonitor.onCalibrationSaved(
                gravity = latestCameraConfig.calibGravity,
                torsoCenter = latestCameraConfig.calibTorsoCenter,
                atMs = clock.now()
            )
        }
        processProblemEvents(events)
    }

    fun acknowledgePhoneMoved() {
        val events = synchronized(problemLock) {
            problemMonitor.acknowledgePhoneMoved(clock.now())
        }
        processProblemEvents(events)
    }

    fun onCameraPermissionResult(granted: Boolean) {
        if (granted) {
            spokenPermissionMissing = false
            cameraSource.recheckPermissionAndBind()
        }
    }

    /** Fallback only when MonitoringService is NOT running. */
    fun onAppBackgroundedFallback() {
        val session = activeSession ?: return
        val stateType = session.state.value.type
        if (stateType == CareStateType.SETUP || stateType == CareStateType.PAUSED) return
        if (_sourceMode.value != InputSourceMode.CAMERA) return

        backgroundedSource = true
        flushAggregator()
        session.pauseSourceForBackground(BACKGROUND_VIEW_LOST_REASON)
        if (stateType == CareStateType.CHANGE_DETECTED) {
            speaker.speakNotice(BACKGROUND_VOICE_NOTICE)
        }
    }

    fun onAppForegroundedFallback() {
        if (backgroundedSource) {
            backgroundedSource = false
            activeSession?.resumeSourceFromBackground()
        }
        if (_sourceMode.value == InputSourceMode.CAMERA) {
            cameraSource.recheckPermissionAndBind()
        }
    }

    fun setGpuEnabled(enabled: Boolean) {
        hostScope.launch {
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
        hostScope.launch {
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
        notifications?.dismissReminder()
        activeSession?.confirm(side)
    }

    fun reject() {
        notifications?.dismissReminder()
        activeSession?.reject()
    }

    fun manualTurn(side: Posture) {
        haptics.stop()
        notifications?.dismissReminder()
        activeSession?.manualTurn(side)
    }

    fun snooze(minutes: Int): Boolean {
        val ok = activeSession?.snooze(minutes) == true
        if (ok) {
            haptics.stop()
            speaker.stop()
            notifications?.dismissReminder()
        }
        return ok
    }

    fun snoozeForMs(durationMs: Long): Boolean {
        val ok = activeSession?.snoozeForMs(durationMs) == true
        if (ok) {
            haptics.stop()
            speaker.stop()
            notifications?.dismissReminder()
        }
        return ok
    }

    fun cancelSnooze(): Boolean {
        return activeSession?.cancelSnooze() == true
    }

    fun pause(reason: String? = null) {
        backgroundedSource = false
        haptics.stop()
        speaker.stop()
        flushAggregator()
        activeSession?.pause(reason)
    }

    fun resume() {
        backgroundedSource = false
        activeSession?.resume()
    }

    fun refreshStats() {
        perfMonitor.refreshSnapshot(clock.now())
    }

    fun exportPerfCsv(context: Context) {
        hostScope.launch {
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

        benchmarkJob = hostScope.launch {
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

    private fun processProblemEvents(events: List<ProblemEvent>) {
        if (events.isEmpty()) return
        val currentList = synchronized(problemLock) {
            cameraSource.phoneMovedOverride = problemMonitor.isPhoneMovedActive
            problemMonitor.currentProblems
        }
        _activeProblems.value = currentList

        for (event in events) {
            when (event) {
                is ProblemEvent.Raised -> {
                    val problem = event.problem
                    notifications?.notifyProblem(problem)
                    val shouldSpeak = problem.mandatoryVoice || !muteNonCriticalProblemVoice
                    if (shouldSpeak) {
                        speaker.speakNotice(problem.voiceLine, useAlarmStream = false)
                    }
                    val viewLostReason = problem.viewLostReason
                    if (viewLostReason != null) {
                        activeSession?.onSourceFailure(viewLostReason)
                    }
                    logProblemHistory(problem.title, event.problem.startedAtMs)
                }
                is ProblemEvent.Cleared -> {
                    notifications?.dismissProblem(event.type)
                    if (event.type.mandatoryVoice &&
                        event.message == "View is clear again"
                    ) {
                        speaker.speakNotice("View is clear again", useAlarmStream = false)
                    }
                    logProblemHistory(event.message, event.atMs)
                }
                is ProblemEvent.LoggedOnly -> {
                    logProblemHistory(event.message, event.atMs)
                }
            }
        }
    }

    private fun logProblemHistory(message: String, atMs: Long) {
        val sid = activeSessionId ?: return
        val pid = currentPatientId ?: LEGACY_PATIENT_ID
        val snapshot = _careState.value
        hostScope.launch {
            repository.recordCareEvent(
                sessionId = sid,
                event = CareEvent.ViewLost(at = atMs, reason = message),
                currentState = snapshot,
                patientId = pid,
                caregiverName = currentCaregiverName
            )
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
                hostScope.launch {
                    preferencesStore.recordGpuFailure(message)
                }
                val sid = activeSessionId
                if (sid != null) {
                    hostScope.launch {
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

        if (!patientChanged && !scheduleChanged && !sourceChanged && !modeChanged && activeSession != null) {
            currentPlan = newPlan
            currentPatientId = newPatientId
            return
        }

        if (patientChanged) {
            val outgoingId = currentPatientId
            val outgoingState = activeSession?.state?.value?.toPersistedState()
            if (outgoingId != null && outgoingState != null) {
                hostScope.launch {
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

        synchronized(problemLock) {
            problemMonitor = ProblemMonitor(
                demoMode = newPlan.demoMode,
                calibratedGravity = latestCameraConfig.calibGravity,
                calibratedTorsoCenter = latestCameraConfig.calibTorsoCenter
            )
            cameraSource.phoneMovedOverride = false
        }
        _activeProblems.value = emptyList()

        currentPatientId = newPatientId
        currentPlan = newPlan
        currentSourceMode = newSourceMode
        currentTurnConfirmationMode = newTurnConfirmationMode
        lastTurnObserveJob?.cancel()
        lastTurnObserveJob = hostScope.launch {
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

        hostScope.launch {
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
            scope = hostScope,
            initialState = initialState,
            turnConfirmationMode = newTurnConfirmationMode
        )
        activeSession = session

        stateForwardJob = hostScope.launch {
            session.state.collect { newState ->
                _careState.value = newState
                cameraSource.updateCareStateForDisplay(newState.type, newState.currentPosture)
                if (newState.alertLevel < 3) {
                    haptics.stop()
                }
                if (newState.type != CareStateType.CHANGE_DETECTED && newState.type != CareStateType.DUE) {
                    notifications?.dismissReminder()
                }
                val persisted = newState.toPersistedState()
                if (persisted != lastSavedPersistedState) {
                    lastSavedPersistedState = persisted
                    preferencesStore.saveEngineStateForPatient(newPatientId, persisted)
                }
            }
        }
        eventsForwardJob = hostScope.launch {
            session.events.collect { _events.value = it }
        }
        eventStreamJob = hostScope.launch {
            session.eventStream.collect { event ->
                val activePlanNow = currentPlan ?: newPlan
                handleCareEvent(sessionId, newPatientId, activePlanNow, event, session.state.value)
            }
        }
        obsForwardJob = hostScope.launch {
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
        perfLoopJob = hostScope.launch {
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

        val nowMs = clock.now()
        val problemEvents = synchronized(problemLock) {
            buildList {
                addAll(problemMonitor.onBatterySample(telemetry.batteryPct, telemetry.isCharging, nowMs))
                addAll(problemMonitor.onThermalSample(telemetry.thermalLevel, telemetry.batteryTempC, nowMs))
            }
        }
        processProblemEvents(problemEvents)

        val baseSampleMs = if (plan.demoMode) Config.SAMPLE_MS_DEMO else Config.SAMPLE_MS_CARE
        val decision = ThermalGovernor.evaluate(telemetry.thermalLevel, baseSampleMs)

        if (mode == InputSourceMode.CAMERA) {
            val isCritical = telemetry.thermalLevel == ThermalLevel.CRITICAL ||
                telemetry.thermalLevel == ThermalLevel.EMERGENCY ||
                telemetry.thermalLevel == ThermalLevel.SHUTDOWN
            if (isCritical) {
                cameraSource.setThermalPaused(false)
                val minMult = (ProblemConfig.THERMAL_CRITICAL_MIN_SAMPLE_MS / baseSampleMs.coerceAtLeast(1L))
                    .toInt()
                    .coerceAtLeast(2)
                cameraSource.setThermalMultiplier(minMult)
            } else {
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
            val sample = perfMonitor.captureSampleEntity(sessionId, nowMs).copy(patientId = activePid)
            repository.insertPerfSample(sample)
        } else {
            perfMonitor.refreshSnapshot(nowMs)
        }
    }

    private fun scheduleThermalResume(
        sessionId: String,
        plan: CarePlan,
        mode: InputSourceMode
    ) {
        if (thermalResumeJob?.isActive == true) return
        thermalResumeJob = hostScope.launch {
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
        hostScope.launch {
            repository.recordCareEvent(
                sessionId = sessionId,
                event = event,
                currentState = stateSnapshot,
                patientId = patientId,
                caregiverName = currentCaregiverName
            )
        }

        when (event) {
            is CareEvent.AlertFired -> {
                haptics.vibrateAlert(event.level)
                notifications?.notifyTurnDue(
                    level = event.level,
                    demoMode = activePlan.demoMode,
                    canSnooze = !stateSnapshot.isSnoozeLimitReached
                )
            }
            is CareEvent.ChangeDetected -> {
                haptics.vibrateChangeDetected()
                notifications?.notifyChangeDetected(event.to)
            }
            is CareEvent.TurnRecorded -> {
                notifications?.dismissReminder()
            }
            is CareEvent.Snoozed -> {
                haptics.stop()
                speaker.stop()
                notifications?.dismissReminder()
                val untilFmt = formatClockTime(event.untilMs)
                notifications?.notifyMonitoring(
                    postureLabel = stateSnapshot.currentPosture.name,
                    nextTurnText = "Snoozed · reminding again at $untilFmt"
                )
            }
            is CareEvent.ViewLost,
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
        hostScope.launch {
            repository.upsertObservationMinute(completed)
        }
    }

    private fun teardownSession() {
        val oldSessionId = activeSessionId
        val completedMinute = aggregator?.flush()
        if (completedMinute != null) {
            hostScope.launch {
                repository.upsertObservationMinute(completedMinute)
            }
        }
        if (oldSessionId != null) {
            val endTime = clock.now()
            hostScope.launch {
                repository.endSession(oldSessionId, endTime)
            }
        }
        aggregator = null
        activeSessionId = null
        perfLoopJob?.cancel()
        perfLoopJob = null
        thermalResumeJob?.cancel()
        thermalResumeJob = null
        stateForwardJob?.cancel()
        stateForwardJob = null
        eventsForwardJob?.cancel()
        eventsForwardJob = null
        eventStreamJob?.cancel()
        eventStreamJob = null
        obsForwardJob?.cancel()
        obsForwardJob = null
        activeSession?.stopSession()
        activeSession = null
    }

    companion object {
        private const val BACKGROUND_VIEW_LOST_REASON = "Camera off: app not visible"
        private const val BACKGROUND_VOICE_NOTICE = "Camera paused. Keep Karvat open to keep watching."
        private const val TEN_MINUTES_MS = 10 * 60_000L
        private const val MAX_10MIN_SAMPLES = 700

        @Volatile
        private var INSTANCE: MonitoringSessionHost? = null

        fun getInstance(context: Context): MonitoringSessionHost =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: MonitoringSessionHost(context.applicationContext).also { INSTANCE = it }
            }
    }
}
