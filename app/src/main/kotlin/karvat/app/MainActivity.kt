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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import karvat.app.camera.CameraConfigStore
import karvat.app.care.MonitorViewModel
import karvat.app.data.AppPreferences
import karvat.app.data.AppPreferencesStore
import karvat.app.data.KarvatDb
import karvat.app.data.KarvatRepository
import karvat.app.debug.DebugDatasetRoute
import karvat.app.ui.CalibrateRoute
import karvat.app.ui.CarePlanScreen
import karvat.app.ui.ConsentScreen
import karvat.app.ui.DebugPoseRoute
import karvat.app.ui.HistoryScreen
import karvat.app.ui.MonitorRoute
import karvat.app.ui.SettingsScreen
import karvat.app.ui.theme.KarvatTheme
import kotlinx.coroutines.launch

private enum class AppSubScreen {
    NONE,
    HISTORY,
    SETTINGS,
    CARE_PLAN,
    CALIBRATE,
    POSE_DEBUG,
    DATASET
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val deepTealArgb = AndroidColor.rgb(0x0F, 0x2A, 0x2E)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(deepTealArgb),
            navigationBarStyle = SystemBarStyle.dark(deepTealArgb)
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
    val appContext = activity.applicationContext
    val monitorViewModel = remember(activity) {
        ViewModelProvider(
            activity,
            MonitorViewModel.Factory(appContext, preferencesStore, configStore, repository)
        )[MonitorViewModel::class.java]
    }
    val voiceAvailability by monitorViewModel.voiceAvailability.collectAsState()
    val postureModelChoice by monitorViewModel.postureModelChoice.collectAsState()

    var subScreen by remember { mutableStateOf(AppSubScreen.NONE) }

    when (subScreen) {
        AppSubScreen.NONE -> MonitorRoute(
            viewModel = monitorViewModel,
            onOpenSettings = { subScreen = AppSubScreen.SETTINGS },
            onOpenHistory = { subScreen = AppSubScreen.HISTORY },
            onBackToSetup = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.HISTORY -> HistoryScreen(
            repository = repository,
            onBack = { subScreen = AppSubScreen.NONE }
        )
        AppSubScreen.SETTINGS -> SettingsScreen(
            sourceMode = prefs.sourceMode,
            plan = prefs.carePlan,
            voiceLanguage = prefs.voiceLanguage,
            voiceAvailability = voiceAvailability,
            postureModelChoice = postureModelChoice,
            loadedModelState = monitorViewModel.loadedModelState,
            onSelectSource = { mode ->
                scope.launch { preferencesStore.setSourceMode(mode) }
            },
            onSelectVoiceLanguage = { language ->
                scope.launch { preferencesStore.setVoiceLanguage(language) }
            },
            onSelectPostureModel = { choice ->
                scope.launch { preferencesStore.setPostureModelChoice(choice) }
            },
            onToggleDemoMode = { enabled ->
                scope.launch { preferencesStore.setDemoMode(enabled) }
            },
            onOpenCarePlan = { subScreen = AppSubScreen.CARE_PLAN },
            onOpenCalibrate = { subScreen = AppSubScreen.CALIBRATE },
            onOpenPoseDebug = { subScreen = AppSubScreen.POSE_DEBUG },
            onOpenDataset = { subScreen = AppSubScreen.DATASET },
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
            onBack = { subScreen = AppSubScreen.SETTINGS },
            onSaved = {
                scope.launch {
                    preferencesStore.markCalibrated()
                    subScreen = AppSubScreen.SETTINGS
                }
            }
        )
        AppSubScreen.POSE_DEBUG -> DebugPoseRoute(
            configStore = configStore,
            onBack = { subScreen = AppSubScreen.SETTINGS }
        )
        AppSubScreen.DATASET -> DebugDatasetRoute(
            configStore = configStore,
            onBack = { subScreen = AppSubScreen.SETTINGS }
        )
    }
}
