package karvat.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import karvat.app.camera.CameraConfigStore
import karvat.app.care.MonitorViewModel
import karvat.app.data.AppPreferences
import karvat.app.data.AppPreferencesStore
import karvat.app.data.InputSourceMode
import karvat.app.data.KarvatDb
import karvat.app.data.KarvatRepository
import karvat.app.debug.DebugDatasetRoute
import karvat.app.debug.DebugTrialsRoute
import karvat.app.ui.CalibrateRoute
import karvat.app.ui.CarePlanScreen
import karvat.app.ui.ConsentScreen
import karvat.app.ui.DebugPoseRoute
import karvat.app.ui.HistoryScreen
import karvat.app.ui.InputSourcePolicy
import karvat.app.ui.MonitorRoute
import karvat.app.ui.SettingsScreen
import karvat.app.ui.StatsScreen
import karvat.app.ui.theme.KarvatTheme
import karvat.core.care.CareStateType
import kotlinx.coroutines.launch

private enum class AppSubScreen {
    NONE,
    HISTORY,
    STATS,
    SETTINGS,
    CARE_PLAN,
    CALIBRATE,
    POSE_DEBUG,
    DATASET,
    TRIALS
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bgArgb = AndroidColor.rgb(0x07, 0x0B, 0x14)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(bgArgb),
            navigationBarStyle = SystemBarStyle.dark(bgArgb)
        )
        setContent {
            KarvatTheme {
                KarvatAppRoot(
                    preferencesStore = remember(applicationContext) {
                        AppPreferencesStore(applicationContext)
                    },
                    configStore = remember(applicationContext) {
                        CameraConfigStore(applicationContext)
                    },
                    repository = remember(applicationContext) {
                        KarvatRepository(KarvatDb.getInstance(applicationContext))
                    }
                )
            }
        }
    }
}

@Composable
private fun KarvatAppRoot(
    preferencesStore: AppPreferencesStore,
    configStore: CameraConfigStore,
    repository: KarvatRepository
) {
    val scope = rememberCoroutineScope()
    val preferences by preferencesStore.preferencesFlow.collectAsState(initial = null)
    val prefs = preferences

    if (prefs == null) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
            }
        }
        return
    }

    when {
        !prefs.hasConsent -> {
            ConsentScreen(
                onAccept = {
                    scope.launch {
                        preferencesStore.saveConsentAccepted(System.currentTimeMillis())
                    }
                }
            )
        }
        prefs.carePlan == null -> {
            CarePlanScreen(
                existingPlan = null,
                existingRotationOrder = prefs.rotationOrder,
                showCancel = false,
                onSave = { plan, order ->
                    scope.launch {
                        preferencesStore.saveCarePlan(plan, order)
                    }
                }
            )
        }
        !prefs.hasCalibrated -> {
            CalibrateRoute(
                configStore = configStore,
                onBack = {
                    scope.launch { preferencesStore.markCalibrated() }
                },
                onSaved = {
                    scope.launch { preferencesStore.markCalibrated() }
                }
            )
        }
        else -> {
            MainMonitorFlow(
                prefs = prefs,
                preferencesStore = preferencesStore,
                configStore = configStore,
                repository = repository
            )
        }
    }
}

@Composable
private fun MainMonitorFlow(
    prefs: AppPreferences,
    preferencesStore: AppPreferencesStore,
    configStore: CameraConfigStore,
    repository: KarvatRepository
) {
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as ComponentActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = activity.applicationContext
    val monitorViewModel = remember(activity) {
        ViewModelProvider(
            activity,
            MonitorViewModel.Factory(appContext, preferencesStore, configStore, repository)
        )[MonitorViewModel::class.java]
    }
    val voiceAvailability by monitorViewModel.voiceAvailability.collectAsState()
    val selectedModel by monitorViewModel.selectedModel.collectAsState()
    val forceLrInDebug by monitorViewModel.forceLrInDebug.collectAsState()
    val careState by monitorViewModel.careState.collectAsState()
    val requestedBackend by monitorViewModel.requestedBackend.collectAsState()
    val activeBackend by monitorViewModel.activeBackend.collectAsState()
    val preferGpu by monitorViewModel.preferGpu.collectAsState()
    val lastGpuError by monitorViewModel.lastGpuError.collectAsState()
    val gpuBlockedMessage by monitorViewModel.gpuBlockedMessage.collectAsState()

    var subScreen by remember { mutableStateOf(AppSubScreen.NONE) }
    var calibrateReturnScreen by remember { mutableStateOf(AppSubScreen.SETTINGS) }

    // Pause monitoring cleanly on app background / screen lock and re-check view on return.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> monitorViewModel.onAppBackgrounded()
                Lifecycle.Event.ON_START -> monitorViewModel.onAppForegrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val safeSourceMode = InputSourcePolicy.effectiveSourceMode(prefs.sourceMode, BuildConfig.DEBUG)
    // Keep CameraPostureSource attached across Monitor/Stats/Trials, but release for preview tools.
    val subScreenOwnsCamera = subScreen == AppSubScreen.CALIBRATE ||
        subScreen == AppSubScreen.POSE_DEBUG ||
        subScreen == AppSubScreen.DATASET
    DisposableEffect(lifecycleOwner, safeSourceMode, subScreenOwnsCamera) {
        if (safeSourceMode == InputSourceMode.CAMERA && !subScreenOwnsCamera) {
            monitorViewModel.attachCameraLifecycle(lifecycleOwner)
        } else {
            monitorViewModel.detachCameraLifecycle()
        }
        onDispose {
            monitorViewModel.detachCameraLifecycle()
        }
    }

    when (subScreen) {
        AppSubScreen.NONE -> MonitorRoute(
            viewModel = monitorViewModel,
            onOpenStats = { subScreen = AppSubScreen.STATS },
            onOpenSettings = { subScreen = AppSubScreen.SETTINGS },
            onOpenHistory = { subScreen = AppSubScreen.HISTORY },
            onOpenCalibrate = {
                calibrateReturnScreen = AppSubScreen.NONE
                subScreen = AppSubScreen.CALIBRATE
            },
            onBackToSetup = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.HISTORY -> HistoryScreen(
            repository = repository,
            onBack = { subScreen = AppSubScreen.NONE }
        )
        AppSubScreen.STATS -> StatsScreen(
            viewModel = monitorViewModel,
            onBack = { subScreen = AppSubScreen.NONE }
        )
        AppSubScreen.SETTINGS -> SettingsScreen(
            sourceMode = InputSourcePolicy.effectiveSourceMode(prefs.sourceMode, BuildConfig.DEBUG),
            plan = prefs.carePlan,
            voiceLanguage = prefs.voiceLanguage,
            voiceAvailability = voiceAvailability,
            selectedModel = selectedModel,
            loadedModelState = monitorViewModel.loadedModelState,
            forceLrInDebug = forceLrInDebug,
            requestedBackend = requestedBackend,
            activeBackend = activeBackend,
            preferGpu = preferGpu,
            gpuError = lastGpuError ?: gpuBlockedMessage,
            gpuBlocked = gpuBlockedMessage != null,
            turnConfirmationMode = prefs.turnConfirmationMode,
            onSelectTurnConfirmationMode = { mode ->
                scope.launch { preferencesStore.setTurnConfirmationMode(mode) }
            },
            onSelectSource = { mode ->
                val safeMode = InputSourcePolicy.effectiveSourceMode(mode, BuildConfig.DEBUG)
                scope.launch { preferencesStore.setSourceMode(safeMode) }
            },
            onSelectVoiceLanguage = { language ->
                scope.launch { preferencesStore.setVoiceLanguage(language) }
            },
            onTestVoice = monitorViewModel::testVoice,
            onSelectPostureModel = { choice ->
                scope.launch { preferencesStore.setPostureModelChoice(choice) }
            },
            onToggleForceLrDebug = { enabled ->
                scope.launch { preferencesStore.setForceLrInDebug(enabled) }
            },
            onToggleGpu = monitorViewModel::setGpuEnabled,
            onToggleDemoMode = { enabled ->
                scope.launch { preferencesStore.setDemoMode(enabled) }
            },
            onOpenStats = { subScreen = AppSubScreen.STATS },
            onOpenCarePlan = { subScreen = AppSubScreen.CARE_PLAN },
            onOpenCalibrate = {
                calibrateReturnScreen = AppSubScreen.SETTINGS
                subScreen = AppSubScreen.CALIBRATE
            },
            onOpenPoseDebug = { subScreen = AppSubScreen.POSE_DEBUG },
            onOpenDataset = { subScreen = AppSubScreen.DATASET },
            onOpenTrials = { subScreen = AppSubScreen.TRIALS },
            onBack = { subScreen = AppSubScreen.NONE }
        )
        AppSubScreen.CARE_PLAN -> CarePlanScreen(
            existingPlan = prefs.carePlan,
            existingRotationOrder = prefs.rotationOrder,
            showCancel = true,
            onSave = { plan, order ->
                scope.launch {
                    preferencesStore.saveCarePlan(plan, order)
                    subScreen = AppSubScreen.SETTINGS
                }
            },
            onCancel = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.CALIBRATE -> CalibrateRoute(
            configStore = configStore,
            runningClockDueAtMs = careState.dueAt.takeIf {
                careState.type != CareStateType.SETUP && careState.type != CareStateType.PAUSED
            },
            onCalibrationChanged = monitorViewModel::onCalibrationChanged,
            onBack = { subScreen = calibrateReturnScreen },
            onSaved = {
                monitorViewModel.onCalibrationChanged()
                scope.launch {
                    preferencesStore.markCalibrated()
                    subScreen = calibrateReturnScreen
                }
            }
        )
        AppSubScreen.POSE_DEBUG -> DebugPoseRoute(
            configStore = configStore,
            preferencesStore = preferencesStore,
            onBack = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.DATASET -> DebugDatasetRoute(
            configStore = configStore,
            onBack = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.TRIALS -> DebugTrialsRoute(
            viewModel = monitorViewModel,
            preferencesStore = preferencesStore,
            onBack = { subScreen = AppSubScreen.SETTINGS }
        )
    }
}
