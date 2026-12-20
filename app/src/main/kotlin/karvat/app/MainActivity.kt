package karvat.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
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
import karvat.app.ui.HelpScreen
import karvat.app.ui.HistoryScreen
import karvat.app.ui.InputSourcePolicy
import karvat.app.ui.MonitorRoute
import karvat.app.ui.NewPatientCalibrationChoiceScreen
import karvat.app.ui.OnboardingGuideScreen
import karvat.app.ui.ReportsScreen
import karvat.app.ui.SettingsScreen
import karvat.app.platform.VoiceLanguage
import karvat.app.ui.StatsScreen
import karvat.app.ui.SwitchPatientScreen
import karvat.app.ui.theme.KarvatTheme
import karvat.core.care.CareStateType
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import kotlinx.coroutines.launch

private fun voiceLanguageForTag(tag: String): VoiceLanguage = when (tag) {
    "ta" -> VoiceLanguage.TAMIL
    "hi" -> VoiceLanguage.HINDI
    else -> VoiceLanguage.ENGLISH
}

private enum class AppSubScreen {
    NONE,
    HISTORY,
    STATS,
    SETTINGS,
    HELP,
    GUIDE,
    REPORTS,
    CARE_PLAN,
    CALIBRATE,
    POSE_DEBUG,
    DATASET,
    TRIALS,
    SWITCH_PATIENT,
    NEW_PATIENT_CONSENT,
    NEW_PATIENT_PLAN,
    NEW_PATIENT_CAL_CHOICE
}

class MainActivity : AppCompatActivity() {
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

    // Default first launch explicitly to English even if the phone system locale is different.
    LaunchedEffect(prefs.hasChosenLanguage, prefs.appLanguageTag) {
        val targetTag = if (prefs.hasChosenLanguage) prefs.appLanguageTag else "en"
        val currentTags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (currentTags != targetTag) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(targetTag))
        }
    }

    when {
        !prefs.hasCompletedGuide -> {
            OnboardingGuideScreen(
                selectedLanguageTag = prefs.appLanguageTag,
                onSelectLanguage = { tag ->
                    scope.launch {
                        preferencesStore.setAppLanguageTag(tag)
                        preferencesStore.setVoiceLanguage(voiceLanguageForTag(tag))
                        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                    }
                },
                onComplete = {
                    scope.launch { preferencesStore.markGuideCompleted() }
                }
            )
        }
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
    val activity = LocalContext.current as AppCompatActivity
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
    var carePlanReturnScreen by remember { mutableStateOf(AppSubScreen.SETTINGS) }
    var switchReturnScreen by remember { mutableStateOf(AppSubScreen.NONE) }
    var calibrateStartAtBack by remember { mutableStateOf(false) }
    var pendingNewConsentAt by remember { mutableStateOf<Long?>(null) }
    var pendingNewPlan by remember { mutableStateOf<CarePlan?>(null) }
    var pendingNewOrder by remember { mutableStateOf<List<Posture>>(emptyList()) }
    var showNotificationRationale by remember { mutableStateOf(false) }
    var askedNotificationThisSession by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        askedNotificationThisSession = true
        if (prefs.carePlan != null && careState.type != CareStateType.PAUSED) {
            monitorViewModel.startForegroundMonitoring()
        }
    }

    // MonitoringService keeps watching in background; fallback runs only when service is not active.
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
    // Stop the camera foreground service only while preview tools own the camera.
    val subScreenOwnsCamera = subScreen == AppSubScreen.CALIBRATE ||
        subScreen == AppSubScreen.POSE_DEBUG ||
        subScreen == AppSubScreen.DATASET
    val isServiceRunning by monitorViewModel.isServiceRunning.collectAsState()

    LaunchedEffect(safeSourceMode, subScreenOwnsCamera, careState.type, prefs.carePlan) {
        val shouldRunService = safeSourceMode == InputSourceMode.CAMERA &&
            !subScreenOwnsCamera &&
            prefs.carePlan != null &&
            careState.type != CareStateType.PAUSED
        if (shouldRunService) {
            val needsNotifPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            if (needsNotifPermission && !askedNotificationThisSession) {
                showNotificationRationale = true
            } else {
                monitorViewModel.startForegroundMonitoring()
            }
        } else if (subScreenOwnsCamera) {
            monitorViewModel.stopForegroundMonitoring()
        }
    }

    if (showNotificationRationale) {
        AlertDialog(
            onDismissRequest = {
                showNotificationRationale = false
                askedNotificationThisSession = true
                monitorViewModel.startForegroundMonitoring()
            },
            title = { Text("Allow notifications") },
            text = {
                Text("Karvat uses notifications to keep monitoring active and send turn reminders when your screen is locked.")
            },
            confirmButton = {
                Button(onClick = {
                    showNotificationRationale = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        monitorViewModel.startForegroundMonitoring()
                    }
                }) {
                    Text("Allow")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showNotificationRationale = false
                    askedNotificationThisSession = true
                    monitorViewModel.startForegroundMonitoring()
                }) {
                    Text("Not now")
                }
            }
        )
    }

    DisposableEffect(lifecycleOwner, safeSourceMode, subScreenOwnsCamera, isServiceRunning) {
        if (safeSourceMode == InputSourceMode.CAMERA && !subScreenOwnsCamera && !isServiceRunning) {
            monitorViewModel.attachCameraLifecycle(lifecycleOwner)
        } else if (subScreenOwnsCamera) {
            monitorViewModel.detachCameraLifecycle()
        }
        onDispose { }
    }

    when (subScreen) {
        AppSubScreen.NONE -> MonitorRoute(
            viewModel = monitorViewModel,
            onOpenStats = { subScreen = AppSubScreen.STATS },
            onOpenSettings = { subScreen = AppSubScreen.SETTINGS },
            onOpenHistory = { subScreen = AppSubScreen.HISTORY },
            onOpenCalibrate = {
                monitorViewModel.stopForegroundMonitoring()
                calibrateStartAtBack = false
                calibrateReturnScreen = AppSubScreen.NONE
                subScreen = AppSubScreen.CALIBRATE
            },
            onEditPatientDetails = {
                carePlanReturnScreen = AppSubScreen.NONE
                subScreen = AppSubScreen.CARE_PLAN
            },
            onSwitchPatient = {
                monitorViewModel.stopForegroundMonitoring()
                switchReturnScreen = AppSubScreen.NONE
                subScreen = AppSubScreen.SWITCH_PATIENT
            },
            hasSeenKeepRunningGuide = prefs.hasSeenKeepRunningGuide,
            onDismissKeepRunningGuide = {
                scope.launch { preferencesStore.markKeepRunningGuideSeen() }
            },
            onSaveCaregiverName = { name ->
                scope.launch { preferencesStore.updateCaregiverName(name) }
            },
            onBackToSetup = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.HISTORY -> HistoryScreen(
            repository = repository,
            patientId = prefs.activePatientId,
            patientAlias = prefs.carePlan?.patientAlias ?: prefs.activeProfile?.alias,
            onCreateReport = { subScreen = AppSubScreen.REPORTS },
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
            muteNonCriticalProblemVoice = prefs.muteNonCriticalProblemVoice,
            onToggleMuteNonCriticalProblemVoice = { muted ->
                scope.launch { preferencesStore.setMuteNonCriticalProblemVoice(muted) }
            },
            appLanguageTag = prefs.appLanguageTag,
            onSelectAppLanguage = { tag ->
                scope.launch {
                    preferencesStore.setAppLanguageTag(tag)
                    preferencesStore.setVoiceLanguage(voiceLanguageForTag(tag))
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                }
            },
            onOpenGuide = { subScreen = AppSubScreen.GUIDE },
            onOpenHelp = { subScreen = AppSubScreen.HELP },
            onOpenReports = { subScreen = AppSubScreen.REPORTS },
            profiles = prefs.profiles,
            activePatientId = prefs.activePatientId,
            onSwitchPatient = {
                monitorViewModel.stopForegroundMonitoring()
                switchReturnScreen = AppSubScreen.SETTINGS
                subScreen = AppSubScreen.SWITCH_PATIENT
            },
            onDeletePatientData = { id ->
                monitorViewModel.deletePatientData(id)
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
            onOpenCarePlan = {
                carePlanReturnScreen = AppSubScreen.SETTINGS
                subScreen = AppSubScreen.CARE_PLAN
            },
            onOpenCalibrate = {
                calibrateStartAtBack = false
                calibrateReturnScreen = AppSubScreen.SETTINGS
                subScreen = AppSubScreen.CALIBRATE
            },
            onOpenPoseDebug = { subScreen = AppSubScreen.POSE_DEBUG },
            onOpenDataset = { subScreen = AppSubScreen.DATASET },
            onOpenTrials = { subScreen = AppSubScreen.TRIALS },
            onBack = { subScreen = AppSubScreen.NONE }
        )
        AppSubScreen.REPORTS -> ReportsScreen(
            repository = repository,
            patientId = prefs.activePatientId ?: "legacy",
            carePlan = prefs.carePlan,
            rotationOrder = prefs.rotationOrder,
            onBack = { subScreen = AppSubScreen.NONE }
        )
        AppSubScreen.HELP -> HelpScreen(
            onBack = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.GUIDE -> OnboardingGuideScreen(
            selectedLanguageTag = prefs.appLanguageTag,
            onSelectLanguage = { tag ->
                scope.launch {
                    preferencesStore.setAppLanguageTag(tag)
                    preferencesStore.setVoiceLanguage(voiceLanguageForTag(tag))
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                }
            },
            onComplete = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.CARE_PLAN -> CarePlanScreen(
            existingPlan = prefs.carePlan,
            existingRotationOrder = prefs.rotationOrder,
            showCancel = true,
            onSave = { plan, order ->
                scope.launch {
                    preferencesStore.saveCarePlan(plan, order)
                    subScreen = carePlanReturnScreen
                }
            },
            onCancel = { subScreen = carePlanReturnScreen }
        )
        AppSubScreen.SWITCH_PATIENT -> SwitchPatientScreen(
            profiles = prefs.profiles,
            activePatientId = prefs.activePatientId,
            onSelectExisting = { profile ->
                if (profile.id != prefs.activePatientId) {
                    scope.launch { preferencesStore.switchToPatient(profile.id) }
                }
                subScreen = AppSubScreen.NONE
            },
            onStartNewPatient = {
                pendingNewConsentAt = null
                pendingNewPlan = null
                pendingNewOrder = emptyList()
                subScreen = AppSubScreen.NEW_PATIENT_CONSENT
            },
            onBack = { subScreen = switchReturnScreen }
        )
        AppSubScreen.NEW_PATIENT_CONSENT -> ConsentScreen(
            onAccept = {
                pendingNewConsentAt = System.currentTimeMillis()
                subScreen = AppSubScreen.NEW_PATIENT_PLAN
            }
        )
        AppSubScreen.NEW_PATIENT_PLAN -> CarePlanScreen(
            existingPlan = null,
            existingRotationOrder = emptyList(),
            showCancel = true,
            onSave = { plan, order ->
                pendingNewPlan = plan
                pendingNewOrder = order
                subScreen = AppSubScreen.NEW_PATIENT_CAL_CHOICE
            },
            onCancel = { subScreen = AppSubScreen.SWITCH_PATIENT }
        )
        AppSubScreen.NEW_PATIENT_CAL_CHOICE -> NewPatientCalibrationChoiceScreen(
            patientAlias = pendingNewPlan?.patientAlias ?: "New patient",
            onKeepCameraAndBed = {
                val plan = pendingNewPlan ?: return@NewPatientCalibrationChoiceScreen
                val consent = pendingNewConsentAt ?: System.currentTimeMillis()
                scope.launch {
                    preferencesStore.createAndSwitchToNewPatient(
                        alias = plan.patientAlias,
                        consentAtMs = consent,
                        plan = plan,
                        rotationOrder = pendingNewOrder
                    )
                    calibrateStartAtBack = true
                    calibrateReturnScreen = AppSubScreen.NONE
                    subScreen = AppSubScreen.CALIBRATE
                }
            },
            onRecalibrateAll = {
                val plan = pendingNewPlan ?: return@NewPatientCalibrationChoiceScreen
                val consent = pendingNewConsentAt ?: System.currentTimeMillis()
                scope.launch {
                    preferencesStore.createAndSwitchToNewPatient(
                        alias = plan.patientAlias,
                        consentAtMs = consent,
                        plan = plan,
                        rotationOrder = pendingNewOrder
                    )
                    calibrateStartAtBack = false
                    calibrateReturnScreen = AppSubScreen.NONE
                    subScreen = AppSubScreen.CALIBRATE
                }
            }
        )
        AppSubScreen.CALIBRATE -> CalibrateRoute(
            configStore = configStore,
            runningClockDueAtMs = careState.dueAt.takeIf {
                careState.type != CareStateType.SETUP && careState.type != CareStateType.PAUSED
            },
            startAtBackReference = calibrateStartAtBack,
            onCalibrationChanged = monitorViewModel::onCalibrationChanged,
            onBack = {
                calibrateStartAtBack = false
                subScreen = calibrateReturnScreen
            },
            onSaved = {
                monitorViewModel.onCalibrationChanged()
                calibrateStartAtBack = false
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
