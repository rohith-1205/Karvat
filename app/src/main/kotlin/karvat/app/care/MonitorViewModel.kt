package karvat.app.care

import android.content.Context
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import karvat.app.camera.CameraConfigStore
import karvat.app.data.AppPreferencesStore
import karvat.app.data.CareEventEntity
import karvat.app.data.InputSourceMode
import karvat.app.data.KarvatRepository
import karvat.app.data.PatientProfile
import karvat.app.platform.PerfSnapshot
import karvat.app.platform.VoiceAvailability
import karvat.app.platform.VoiceLanguage
import karvat.app.pose.LoadedLrModelState
import karvat.app.pose.PostureModelChoice
import karvat.app.pose.SelectedModel
import karvat.app.service.MonitoringService
import karvat.core.care.ActiveProblem
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.model.CarePlan
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.posture.DisplayPostureSnapshot
import karvat.core.posture.PostureEvaluation
import kotlinx.coroutines.flow.StateFlow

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
 * Thin UI bridge over the app-scoped [MonitoringSessionHost].
 * The running session, CameraX binding, alerts, voice, sensors, and Room writes live in
 * [MonitoringSessionHost] / [MonitoringService] so monitoring survives app switching & screen lock.
 */
class MonitorViewModel(
    appContext: Context,
    @Suppress("UNUSED_PARAMETER") preferencesStore: AppPreferencesStore,
    @Suppress("UNUSED_PARAMETER") configStore: CameraConfigStore,
    @Suppress("UNUSED_PARAMETER") val repository: KarvatRepository
) : ViewModel() {

    private val appCtx = appContext.applicationContext
    private val host = MonitoringSessionHost.getInstance(appCtx)

    val loadedModelState: LoadedLrModelState get() = host.loadedModelState
    val careState: StateFlow<CareState> get() = host.careState
    val events: StateFlow<List<CareEvent>> get() = host.events
    val latestObservation: StateFlow<PostureObservation?> get() = host.latestObservation
    val sourceMode: StateFlow<InputSourceMode> get() = host.sourceMode
    val activeProfile: StateFlow<PatientProfile?> get() = host.activeProfile
    val plan: StateFlow<CarePlan?> get() = host.plan
    val rotationOrder: StateFlow<List<Posture>> get() = host.rotationOrder
    val voiceLanguage: StateFlow<VoiceLanguage> get() = host.voiceLanguage
    val forceLrInDebug: StateFlow<Boolean> get() = host.forceLrInDebug
    val preferGpu: StateFlow<Boolean> get() = host.preferGpu
    val gpuBlockedMessage: StateFlow<String?> get() = host.gpuBlockedMessage
    val selectedModel: StateFlow<SelectedModel> get() = host.selectedModel
    val postureModelChoice: StateFlow<PostureModelChoice> get() = host.postureModelChoice
    val lastTurnFromDb: StateFlow<CareEventEntity?> get() = host.lastTurnFromDb
    val sessionStartedAtMs: StateFlow<Long> get() = host.sessionStartedAtMs
    val last10MinCounts: StateFlow<Map<Posture, Int>> get() = host.last10MinCounts
    val last10MinUnclearPct: StateFlow<Float> get() = host.last10MinUnclearPct
    val benchmarkState: StateFlow<BenchmarkState> get() = host.benchmarkState
    val cameraConfig: StateFlow<CameraConfig> get() = host.cameraConfig
    val isCameraActive: StateFlow<Boolean> get() = host.isCameraActive
    val cameraError: StateFlow<String?> get() = host.cameraError
    val cameraPermissionMissing: StateFlow<Boolean> get() = host.cameraPermissionMissing
    val activeBackend: StateFlow<String> get() = host.activeBackend
    val requestedBackend: StateFlow<String> get() = host.requestedBackend
    val lastGpuError: StateFlow<String?> get() = host.lastGpuError
    val previewFrameSize: StateFlow<Pair<Int, Int>> get() = host.previewFrameSize
    val latestFrame: StateFlow<PoseFrame?> get() = host.latestFrame
    val latestPickedPoseIndex: StateFlow<Int?> get() = host.latestPickedPoseIndex
    val latestEvaluation: StateFlow<PostureEvaluation?> get() = host.latestEvaluation
    val displayPosture: StateFlow<DisplayPostureSnapshot?> get() = host.displayPosture
    val fakeSelectedPosture: StateFlow<Posture> get() = host.fakeSelectedPosture
    val voiceAvailability: StateFlow<VoiceAvailability> get() = host.voiceAvailability
    val perfSnapshot: StateFlow<PerfSnapshot> get() = host.perfSnapshot
    val activeProblems: StateFlow<List<ActiveProblem>> get() = host.activeProblems
    val isServiceRunning: StateFlow<Boolean> get() = MonitoringService.isRunning

    fun startForegroundMonitoring() {
        MonitoringService.start(appCtx)
    }

    fun stopForegroundMonitoring() {
        MonitoringService.stop(appCtx)
    }

    fun attachCameraLifecycle(owner: LifecycleOwner) {
        if (!MonitoringService.isRunning.value) {
            host.attachServiceLifecycle(owner)
        }
    }

    fun detachCameraLifecycle() {
        if (!MonitoringService.isRunning.value) {
            host.detachServiceLifecycle()
        }
    }

    fun attachHomePreview(previewView: PreviewView?) {
        host.attachHomePreview(previewView)
    }

    fun onCalibrationChanged() {
        host.onCalibrationChanged()
    }

    fun acknowledgePhoneMoved() {
        host.acknowledgePhoneMoved()
    }

    fun onCameraPermissionResult(granted: Boolean) {
        host.onCameraPermissionResult(granted)
    }

    fun onAppBackgrounded() {
        // Keep monitoring uninterrupted when the foreground camera service is active.
        if (MonitoringService.isRunning.value) return
        host.onAppBackgroundedFallback()
    }

    fun onAppForegrounded() {
        if (MonitoringService.isRunning.value) return
        host.onAppForegroundedFallback()
    }

    fun setGpuEnabled(enabled: Boolean) {
        host.setGpuEnabled(enabled)
    }

    fun selectFakePosture(posture: Posture) {
        host.selectFakePosture(posture)
    }

    fun testVoice() {
        host.testVoice()
    }

    fun deletePatientData(patientId: String) {
        host.deletePatientData(patientId)
    }

    fun confirm(side: Posture? = null) {
        host.confirm(side)
    }

    fun reject() {
        host.reject()
    }

    fun manualTurn(side: Posture) {
        host.manualTurn(side)
    }

    fun snooze(minutes: Int) {
        host.snooze(minutes)
    }

    fun snoozeForMs(durationMs: Long) {
        host.snoozeForMs(durationMs)
    }

    fun cancelSnooze() {
        host.cancelSnooze()
    }

    fun pause() {
        host.pause()
        MonitoringService.stop(appCtx)
    }

    fun resume() {
        host.resume()
        if (host.sourceMode.value == InputSourceMode.CAMERA) {
            MonitoringService.start(appCtx)
        }
    }

    fun refreshStats() {
        host.refreshStats()
    }

    fun exportPerfCsv(context: Context) {
        host.exportPerfCsv(context)
    }

    fun startBenchmark() {
        host.startBenchmark()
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
