package karvat.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import karvat.app.R
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import karvat.app.care.MonitorViewModel
import karvat.app.data.CareEventEntity
import karvat.app.data.InputSourceMode
import karvat.app.pose.SelectedModel
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.AppBackground
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.FakeBannerRed
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PostureGrey
import karvat.app.ui.theme.PostureSky
import karvat.app.ui.theme.PrimaryEnd
import karvat.app.ui.theme.PrimaryGradient
import karvat.app.ui.theme.PrimaryStart
import karvat.app.ui.theme.StrokeSubtle
import karvat.app.ui.theme.SuccessGreen
import karvat.app.ui.theme.SurfaceCard
import karvat.app.ui.theme.SurfaceElevated
import karvat.app.ui.theme.TextPrimary
import karvat.app.ui.theme.TextSecondary
import karvat.core.care.CareConfig
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.care.Evidence
import karvat.core.care.ProblemAction
import karvat.core.care.ProblemSeverity
import karvat.core.care.TurnStage
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.posture.CameraConfig
import karvat.core.posture.DisplayPostureSnapshot
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val NIGHT_DIM_DELAY_MS = 30_000L
private val CARD_CORNER = 24.dp

/** Entry point for MonitorScreen; keeps turning clock & alerts active even if camera permission is missing. */
@Composable
fun MonitorRoute(
    viewModel: MonitorViewModel,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenCalibrate: () -> Unit = {},
    onEditPatientDetails: () -> Unit = {},
    onSwitchPatient: () -> Unit = {},
    onSaveCaregiverName: (String?) -> Unit = {},
    hasSeenKeepRunningGuide: Boolean = true,
    onDismissKeepRunningGuide: () -> Unit = {},
    onBackToSetup: () -> Unit
) {
    MonitorScreen(
        viewModel = viewModel,
        onOpenStats = onOpenStats,
        onOpenSettings = onOpenSettings,
        onOpenHistory = onOpenHistory,
        onOpenCalibrate = onOpenCalibrate,
        onEditPatientDetails = onEditPatientDetails,
        onSwitchPatient = onSwitchPatient,
        onSaveCaregiverName = onSaveCaregiverName,
        hasSeenKeepRunningGuide = hasSeenKeepRunningGuide,
        onDismissKeepRunningGuide = onDismissKeepRunningGuide
    )
}

/** Main bedside turning monitor screen with live camera card, countdown ring, posture card, and alerts. */
@Composable
fun MonitorScreen(
    viewModel: MonitorViewModel,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenCalibrate: () -> Unit = {},
    onEditPatientDetails: () -> Unit = {},
    onSwitchPatient: () -> Unit = {},
    onSaveCaregiverName: (String?) -> Unit = {},
    hasSeenKeepRunningGuide: Boolean = true,
    onDismissKeepRunningGuide: () -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current

    val careState by viewModel.careState.collectAsState()
    val events by viewModel.events.collectAsState()
    val lastTurnFromDb by viewModel.lastTurnFromDb.collectAsState()
    val latestObservation by viewModel.latestObservation.collectAsState()
    val sourceMode by viewModel.sourceMode.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val plan by viewModel.plan.collectAsState()
    val rotationOrder by viewModel.rotationOrder.collectAsState()
    val isCameraActive by viewModel.isCameraActive.collectAsState()
    val cameraError by viewModel.cameraError.collectAsState()
    val permissionMissing by viewModel.cameraPermissionMissing.collectAsState()
    val fakeSelectedPosture by viewModel.fakeSelectedPosture.collectAsState()
    val selectedModel by viewModel.selectedModel.collectAsState()
    val voiceLanguage by viewModel.voiceLanguage.collectAsState()
    val voiceAvailability by viewModel.voiceAvailability.collectAsState()
    val cameraConfig by viewModel.cameraConfig.collectAsState()
    val previewFrameSize by viewModel.previewFrameSize.collectAsState()
    val latestFrame by viewModel.latestFrame.collectAsState()
    val latestPickedPoseIndex by viewModel.latestPickedPoseIndex.collectAsState()
    val displayPosture by viewModel.displayPosture.collectAsState()
    val activeProblems by viewModel.activeProblems.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onCameraPermissionResult(granted)
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastTouchMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isDimmed by remember { mutableStateOf(false) }
    var showManualSidePicker by remember { mutableStateOf(false) }
    var showPatientSheet by remember { mutableStateOf(false) }
    var showCameraPreview by remember { mutableStateOf(true) }

    // Keep the screen awake at the bedside while monitoring.
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    // 1-second UI clock for smooth countdowns and night-mode auto-dim check.
    LaunchedEffect(Unit) {
        while (true) {
            val current = System.currentTimeMillis()
            nowMs = current
            val suppressDim = careState.alertLevel >= 3 || careState.type == CareStateType.CHANGE_DETECTED
            if (suppressDim) {
                lastTouchMs = current
                isDimmed = false
            } else if (!isDimmed && current - lastTouchMs >= NIGHT_DIM_DELAY_MS) {
                isDimmed = true
            }
            delay(1_000L)
        }
    }

    // Wake immediately on urgent alerts or confirm prompts.
    LaunchedEffect(careState.alertLevel, careState.type) {
        if (careState.alertLevel >= 3 || careState.type == CareStateType.CHANGE_DETECTED) {
            lastTouchMs = System.currentTimeMillis()
            isDimmed = false
        }
    }

    // Adjust window brightness softly during night dimming and restore on leave.
    val activity = context as? Activity
    DisposableEffect(activity, isDimmed) {
        val window = activity?.window
        if (window != null) {
            val params = window.attributes
            params.screenBrightness = if (isDimmed) {
                0.05f
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = params
        }
        onDispose {
            if (window != null) {
                val params = window.attributes
                params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = params
            }
        }
    }

    val wakeInteraction = {
        lastTouchMs = System.currentTimeMillis()
        isDimmed = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed }) {
                            wakeInteraction()
                        }
                    }
                }
            }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(innerPadding)
                    .padding(horizontal = 18.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MonitorTopBar(
                    stateType = careState.type,
                    patientAlias = plan?.patientAlias ?: activeProfile?.alias ?: "Patient",
                    selectedModel = selectedModel,
                    showCameraActiveDot = sourceMode == InputSourceMode.CAMERA && isCameraActive,
                    onPatientClick = { showPatientSheet = true },
                    onOpenStats = onOpenStats,
                    onOpenHistory = onOpenHistory,
                    onOpenSettings = onOpenSettings
                )

                if (sourceMode == InputSourceMode.FAKE) {
                    FakeInputPanel(
                        selectedPosture = fakeSelectedPosture,
                        onSelectPosture = viewModel::selectFakePosture
                    )
                }

                if (plan?.demoMode == true) {
                    BannerStrip(
                        text = "DEMO MODE · simulated timing (30s interval)",
                        containerColor = AmberAccent,
                        contentColor = DarkInk
                    )
                }

                val voiceBanner = voiceAvailability.statusBanner(voiceLanguage)
                if (voiceBanner == "Voice unavailable on this phone") {
                    BannerStrip(
                        text = voiceBanner,
                        containerColor = CoralAlert,
                        contentColor = DarkInk
                    )
                }

                // One-time guide card for iQOO/vivo background power & auto-start settings.
                if (!hasSeenKeepRunningGuide) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Assertive },
                        shape = RoundedCornerShape(18.dp),
                        color = SurfaceElevated,
                        border = BorderStroke(1.dp, Mint.copy(alpha = 0.65f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Keep Karvat running in background",
                                style = MaterialTheme.typography.titleMedium,
                                color = Mint,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Allow unrestricted battery use (iQOO/vivo: background power + auto-start) so reminders fire with the screen locked.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                                ) {
                                    Text("Battery", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                        }
                                        context.startActivity(intent)
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                                ) {
                                    Text("App info", maxLines = 1)
                                }
                                Button(
                                    onClick = onDismissKeepRunningGuide,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                                ) {
                                    Text("Got it", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // Active ProblemMonitor banners (each shows one clear action).
                activeProblems.forEach { problem ->
                    val accent = when (problem.severity) {
                        ProblemSeverity.URGENT -> CoralAlert
                        ProblemSeverity.WARNING -> AmberAccent
                        ProblemSeverity.INFO -> PostureSky
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Assertive },
                        shape = RoundedCornerShape(18.dp),
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.5.dp, accent)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                    Text(
                                        text = problem.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Clock still running",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                                Button(
                                    onClick = {
                                        when (problem.action) {
                                            ProblemAction.RECALIBRATE -> onOpenCalibrate()
                                            ProblemAction.VIEW_FINE_CONTINUE -> viewModel.acknowledgePhoneMoved()
                                            ProblemAction.CHECK_VIEW -> {
                                                if (problem.type == karvat.core.care.ProblemType.PHONE_TILTED) {
                                                    onOpenCalibrate()
                                                } else {
                                                    showCameraPreview = true
                                                }
                                            }
                                            ProblemAction.PLUG_IN,
                                            ProblemAction.COOL_DOWN -> onOpenStats()
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = DarkInk)
                                ) {
                                    Text(problem.action.label, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                            if (problem.type == karvat.core.care.ProblemType.PHONE_MOVED) {
                                OutlinedButton(
                                    onClick = viewModel::acknowledgePhoneMoved,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp)
                                ) {
                                    Text("View is fine, continue", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                if (permissionMissing && sourceMode == InputSourceMode.CAMERA) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Assertive },
                        shape = RoundedCornerShape(18.dp),
                        color = CoralAlert.copy(alpha = 0.16f),
                        border = BorderStroke(1.5.dp, CoralAlert)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Camera permission needed",
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                style = MaterialTheme.typography.titleMedium,
                                color = CoralAlert,
                                fontWeight = FontWeight.Bold
                            )
                            Button(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CoralAlert,
                                    contentColor = DarkInk
                                )
                            ) {
                                Text("Grant", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else if (cameraError != null && sourceMode == InputSourceMode.CAMERA) {
                    BannerStrip(
                        text = cameraError!!,
                        containerColor = CoralAlert,
                        contentColor = DarkInk
                    )
                } else if (careState.type == CareStateType.VIEW_LOST && careState.viewLostReason != null) {
                    BannerStrip(
                        text = careState.viewLostReason!!,
                        containerColor = CoralAlert,
                        contentColor = DarkInk
                    )
                }

                if (sourceMode == InputSourceMode.CAMERA && !permissionMissing) {
                    LiveCameraCard(
                        showPreview = showCameraPreview,
                        isCameraActive = isCameraActive,
                        cameraConfig = cameraConfig,
                        previewFrameSize = previewFrameSize,
                        latestFrame = latestFrame,
                        pickedPoseIndex = latestPickedPoseIndex,
                        patientPosture = latestObservation?.posture ?: Posture.NO_PERSON,
                        onAttachPreview = viewModel::attachHomePreview,
                        onTogglePreview = { showCameraPreview = !showCameraPreview },
                        onRecalibrate = onOpenCalibrate
                    )
                }

                CountdownHeroCard(
                    careState = careState,
                    events = events,
                    lastTurnFromDb = lastTurnFromDb,
                    rotationOrder = rotationOrder,
                    intervalMs = if (plan?.demoMode == true) {
                        CareConfig.DEMO_INTERVAL
                    } else {
                        (plan?.intervalMin ?: 120) * CareConfig.MS_PER_MINUTE
                    },
                    nowMs = nowMs
                )

                PostureStatusCard(
                    careState = careState,
                    latestObservation = latestObservation,
                    displayPosture = displayPosture,
                    showRecalibrate = sourceMode == InputSourceMode.CAMERA &&
                        (careState.type == CareStateType.VIEW_LOST ||
                            latestObservation?.posture?.isValid == false),
                    onRecalibrateClick = onOpenCalibrate
                )

                val isActivelySnoozed = careState.isSnoozedAt(nowMs)
                val showSnoozeButtons = careState.canSnooze()
                val demoMode = plan?.demoMode == true

                MonitorActionButtons(
                    isPaused = careState.type == CareStateType.PAUSED,
                    demoMode = demoMode,
                    showSnoozeButtons = showSnoozeButtons,
                    snoozeLimitReached = careState.isSnoozeLimitReached,
                    snoozedUntilMs = careState.snoozedUntil.takeIf { isActivelySnoozed },
                    nowMs = nowMs,
                    onManualTurnClick = { showManualSidePicker = true },
                    onPauseResumeClick = {
                        if (careState.type == CareStateType.PAUSED) {
                            viewModel.resume()
                        } else {
                            viewModel.pause()
                        }
                    },
                    onSnoozeMs = viewModel::snoozeForMs,
                    onCancelSnooze = viewModel::cancelSnooze
                )
            }
        }

        if (careState.alertLevel >= 3 && !careState.isSnoozedAt(nowMs)) {
            Level3AlertOverlay(
                patientAlias = plan?.patientAlias ?: "Patient",
                overdueMs = (nowMs - careState.dueAt).coerceAtLeast(0L),
                demoMode = plan?.demoMode == true,
                snoozeLimitReached = careState.isSnoozeLimitReached,
                onTurnedClick = { showManualSidePicker = true },
                onSnoozeMs = viewModel::snoozeForMs
            )
        }

        if (careState.type == CareStateType.CHANGE_DETECTED && careState.detectedPosture != null) {
            ConfirmTurnBottomSheet(
                detectedPosture = careState.detectedPosture!!,
                suggestedSide = careState.suggestedSide,
                onConfirm = { chosen -> viewModel.confirm(chosen) },
                onReject = { viewModel.reject() }
            )
        }

        if (showManualSidePicker) {
            ManualTurnDialog(
                suggested = suggestedNextPosture(careState.currentPosture, rotationOrder),
                onSelectSide = { side ->
                    showManualSidePicker = false
                    viewModel.manualTurn(side)
                },
                onDismiss = { showManualSidePicker = false }
            )
        }

        if (showPatientSheet) {
            PatientQuickSheet(
                alias = plan?.patientAlias ?: activeProfile?.alias ?: "Patient",
                initialCaregiverName = activeProfile?.caregiverName.orEmpty(),
                onSaveCaregiverName = { name ->
                    onSaveCaregiverName(name)
                    showPatientSheet = false
                },
                onEditDetails = {
                    showPatientSheet = false
                    onEditPatientDetails()
                },
                onSwitchPatient = {
                    showPatientSheet = false
                    onSwitchPatient()
                },
                onDismiss = { showPatientSheet = false }
            )
        }

        if (isDimmed) {
            NightDimOverlay(onWake = wakeInteraction)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatientQuickSheet(
    alias: String,
    initialCaregiverName: String,
    onSaveCaregiverName: (String?) -> Unit,
    onEditDetails: () -> Unit,
    onSwitchPatient: () -> Unit,
    onDismiss: () -> Unit
) {
    var caregiverText by remember(initialCaregiverName) { mutableStateOf(initialCaregiverName) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Patient · $alias",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold
            )
            OutlinedTextField(
                value = caregiverText,
                onValueChange = { caregiverText = it },
                label = { Text("Caregiver name (optional)") },
                placeholder = { Text("Shown as \"Confirmed by ...\" in history") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onSaveCaregiverName(caregiverText.trim().takeIf { it.isNotBlank() }) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
            ) {
                Text("Save caregiver name", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onEditDetails,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
            ) {
                Text("Edit details", fontWeight = FontWeight.Bold, color = TextPrimary)
            }
            OutlinedButton(
                onClick = onSwitchPatient,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f))
            ) {
                Text("Switch patient", fontWeight = FontWeight.Bold, color = AmberAccent)
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonitorTopBar(
    stateType: CareStateType,
    patientAlias: String,
    selectedModel: SelectedModel,
    showCameraActiveDot: Boolean,
    onPatientClick: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StateBadge(stateType = stateType)
            OutlinedButton(
                onClick = onOpenStats,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, StrokeSubtle)
            ) {
                Text("Stats", maxLines = 1, color = TextPrimary)
            }
            OutlinedButton(
                onClick = onOpenHistory,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, StrokeSubtle)
            ) {
                Text("History", maxLines = 1, color = TextPrimary)
            }
            OutlinedButton(
                onClick = onOpenSettings,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, StrokeSubtle)
            ) {
                Text("Settings", maxLines = 1, color = TextPrimary)
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = SurfaceElevated,
                border = BorderStroke(1.dp, Mint.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .clickable(onClick = onPatientClick)
                    .semantics { contentDescription = "Active patient $patientAlias. Tap to edit or switch patient." }
            ) {
                Text(
                    text = patientAlias,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = SurfaceElevated,
                border = BorderStroke(1.dp, PrimaryStart.copy(alpha = 0.5f))
            ) {
                Text(
                    text = selectedModel.choice.label,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = PrimaryStart,
                    fontWeight = FontWeight.Bold
                )
            }
            if (selectedModel.isExperimental) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = AmberAccent
                ) {
                    Text(
                        text = "Experimental — not validated",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = DarkInk,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (showCameraActiveDot) {
                PulsingCameraIndicator(label = "Camera active")
            }
        }
    }
}

@Composable
private fun LiveCameraCard(
    showPreview: Boolean,
    isCameraActive: Boolean,
    cameraConfig: CameraConfig,
    previewFrameSize: Pair<Int, Int>,
    latestFrame: PoseFrame?,
    pickedPoseIndex: Int?,
    patientPosture: Posture,
    onAttachPreview: (PreviewView?) -> Unit,
    onTogglePreview: () -> Unit,
    onRecalibrate: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CARD_CORNER),
        color = SurfaceCard,
        border = BorderStroke(1.dp, StrokeSubtle)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SurfaceElevated,
                    border = BorderStroke(1.dp, PrimaryStart.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isCameraActive) {
                            PulsingDot()
                        }
                        Text(
                            text = "On this phone only",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isCameraActive) SuccessGreen else TextSecondary
                        )
                    }
                }
                Text(
                    text = if (showPreview) "Live 4:3" else "Preview hidden",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
            }

            AnimatedVisibility(visible = showPreview) {
                val context = LocalContext.current
                val previewView = remember(context) {
                    PreviewView(context).apply {
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                    }
                }
                DisposableEffect(previewView) {
                    onAttachPreview(previewView)
                    onDispose { onAttachPreview(null) }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(AppBackground)
                        .semantics { contentDescription = "Live bedside camera preview with posture skeleton" }
                ) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize()
                    )
                    BedQuadOverlay(
                        bedQuad = cameraConfig.bedQuad,
                        extraRotationDegrees = cameraConfig.extraRotationDeg,
                        frameWidth = previewFrameSize.first,
                        frameHeight = previewFrameSize.second,
                        borderColor = PrimaryStart.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxSize()
                    )
                    PoseSkeletonOverlay(
                        poses = latestFrame?.poses.orEmpty(),
                        extraRotationDegrees = cameraConfig.extraRotationDeg,
                        frameWidth = previewFrameSize.first,
                        frameHeight = previewFrameSize.second,
                        pickedPoseIndex = pickedPoseIndex,
                        patientPosture = patientPosture,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRecalibrate,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, StrokeSubtle)
                ) {
                    Text(
                        text = "Recalibrate",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AmberAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedButton(
                    onClick = onTogglePreview,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, StrokeSubtle)
                ) {
                    Text(
                        text = if (showPreview) "Hide preview" else "Show preview",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun StateBadge(stateType: CareStateType) {
    val (bg, fg) = when (stateType) {
        CareStateType.MONITORING -> SuccessGreen to DarkInk
        CareStateType.DUE -> AmberAccent to DarkInk
        CareStateType.CHANGE_DETECTED -> PostureSky to DarkInk
        CareStateType.VIEW_LOST -> CoralAlert to DarkInk
        CareStateType.PAUSED -> PostureGrey to TextPrimary
        CareStateType.CALIBRATING -> AmberAccent to DarkInk
        CareStateType.SETUP -> PostureGrey to TextPrimary
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg
    ) {
        Text(
            text = stateType.name.replace('_', ' '),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun PulsingDot() {
    val transition = rememberInfiniteTransition(label = "camera_pulse")
    val dotAlpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_alpha"
    )
    Box(
        modifier = Modifier
            .size(10.dp)
            .alpha(dotAlpha)
            .background(SuccessGreen, CircleShape)
    )
}

@Composable
private fun PulsingCameraIndicator(label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PulsingDot()
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = SuccessGreen
        )
    }
}

@Composable
private fun BannerStrip(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.titleMedium,
            color = contentColor,
            fontWeight = FontWeight.Bold
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FakeInputPanel(
    selectedPosture: Posture,
    onSelectPosture: (Posture) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CARD_CORNER),
        color = FakeBannerRed,
        border = BorderStroke(1.5.dp, TextPrimary.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "FAKE INPUT · TESTING MODE",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FAKE_TEST_POSTURES.forEach { posture ->
                    val selected = posture == selectedPosture
                    Button(
                        onClick = { onSelectPosture(posture) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) TextPrimary else SurfaceCard,
                            contentColor = if (selected) DarkInk else TextPrimary
                        )
                    ) {
                        Text(
                            text = fakeButtonLabel(posture),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CountdownHeroCard(
    careState: CareState,
    events: List<CareEvent>,
    lastTurnFromDb: CareEventEntity?,
    rotationOrder: List<Posture>,
    intervalMs: Long,
    nowMs: Long
) {
    val remainingMs = careState.dueAt - nowMs
    val isSetup = careState.type == CareStateType.SETUP
    val isDue = !isSetup && (careState.type == CareStateType.DUE || remainingMs <= 0L || careState.alertLevel > 0)
    val isLevel3 = careState.alertLevel >= 3
    val safeInterval = intervalMs.coerceAtLeast(1_000L)
    val progress = if (isSetup) {
        0f
    } else if (remainingMs <= 0L) {
        1f
    } else {
        (remainingMs.toFloat() / safeInterval.toFloat()).coerceIn(0f, 1f)
    }

    val ringTime = when {
        isSetup -> "--:--:--"
        remainingMs > 0L -> formatDurationHms(remainingMs)
        else -> "+${formatDurationHms(-remainingMs)}"
    }
    val ringCaption = when {
        isSetup -> "Waiting for posture"
        remainingMs <= 0L -> "Overdue by"
        else -> "Next turn in"
    }

    val timeInPositionMs = if (isSetup) {
        0L
    } else {
        (nowMs - careState.lastConfirmedAt).coerceAtLeast(careState.timeInPositionMs)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CARD_CORNER),
        color = SurfaceCard,
        border = BorderStroke(
            width = if (isDue || isLevel3) 1.5.dp else 1.dp,
            color = when {
                isLevel3 -> CoralAlert
                isDue -> AmberAccent
                else -> StrokeSubtle
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CountdownRing(
                progress = progress,
                timeText = ringTime,
                captionText = ringCaption,
                isDue = isDue,
                isLevel3 = isLevel3
            )

            if (careState.snoozedUntil != null && careState.snoozedUntil!! > nowMs) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = AmberAccent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Snoozed until ${formatClockTime(careState.snoozedUntil!!)}",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = AmberAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Time in position",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextSecondary
                    )
                    Text(
                        text = formatDurationHms(timeInPositionMs),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = lastTurnSummary(careState, events, lastTurnFromDb),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                val suggested = suggestedNextPosture(careState.currentPosture, rotationOrder)
                if (suggested != null && !isSetup) {
                    Text(
                        text = "Suggested next side: ${postureDisplayLabel(suggested)}",
                        style = MaterialTheme.typography.titleMedium,
                        color = PrimaryEnd,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun PostureStatusCard(
    careState: CareState,
    latestObservation: PostureObservation?,
    displayPosture: DisplayPostureSnapshot? = null,
    showRecalibrate: Boolean = false,
    onRecalibrateClick: () -> Unit = {}
) {
    val isViewLost = careState.type == CareStateType.VIEW_LOST
    val mainPosture = when {
        isViewLost -> Posture.UNCLEAR
        careState.type == CareStateType.SETUP -> latestObservation?.posture ?: Posture.NO_PERSON
        else -> careState.currentPosture
    }
    val accent = if (isViewLost) CoralAlert else postureColor(mainPosture)
    val confPct = ((latestObservation?.confidence ?: 0f) * 100f).roundToInt()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CARD_CORNER),
        color = SurfaceCard,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = accent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                ) {
                    PostureSilhouette(
                        posture = mainPosture,
                        tint = accent,
                        size = 64.dp,
                        modifier = Modifier.padding(6.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isViewLost) "Camera view" else "Stable position",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary
                    )
                    Text(
                        text = if (isViewLost) "View lost" else postureDisplayLabel(mainPosture),
                        style = MaterialTheme.typography.headlineMedium,
                        color = accent,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2
                    )
                    val subtitle = when {
                        isViewLost -> careState.viewLostReason ?: "Check camera view"
                        careState.type == CareStateType.SETUP -> "Waiting for first valid posture"
                        else -> "Confirmed by CareEngine"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }

                Text(
                    text = if (latestObservation != null && latestObservation.posture.isValid && !isViewLost) {
                        "$confPct%"
                    } else {
                        "--"
                    },
                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }

            if (!isViewLost) {
                val activeSegPosture = careState.activeSegmentPosture
                val segTotalSec = (careState.timeInPositionMs.coerceAtLeast(0L)) / 1_000L
                val segTimeText = String.format(Locale.US, "%02d:%02d", segTotalSec / 60L, segTotalSec % 60L)
                val (stageText, stageColor) = when (careState.turnStage) {
                    TurnStage.TURN_SEEN -> {
                        val target = careState.seenPosture ?: activeSegPosture
                        "Turning… ${postureDisplayLabel(target)} seen" to AmberAccent
                    }
                    TurnStage.TURN_COUNTED -> {
                        "Turn counted · ${postureDisplayLabel(activeSegPosture)} · $segTimeText" to Mint
                    }
                    TurnStage.TURN_CANCELLED -> {
                        val back = careState.turnCancelledPosture ?: careState.currentPosture
                        "Turn cancelled — back on ${postureDisplayLabel(back)}" to PostureGrey
                    }
                    TurnStage.WATCHING -> {
                        if (careState.type != CareStateType.SETUP && activeSegPosture.isValid) {
                            "Watching · ${postureDisplayLabel(activeSegPosture)}" to postureColor(activeSegPosture)
                        } else {
                            "Watching" to TextSecondary
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = stageColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, stageColor.copy(alpha = 0.7f)),
                    modifier = Modifier.heightIn(min = 34.dp)
                ) {
                    Text(
                        text = stageText,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = stageColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (careState.type != CareStateType.SETUP && activeSegPosture.isValid) {
                    Text(
                        text = "Now: ${postureDisplayLabel(activeSegPosture)} · $segTimeText",
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = postureColor(activeSegPosture),
                        fontWeight = FontWeight.Bold
                    )
                }
                val nowLabel = displayPosture?.nowSeeingLabel
                    ?: latestObservation?.let { postureDisplayLabel(it.posture) }
                    ?: "--"
                val isDimmed = displayPosture?.isDimmedLowConfidence == true
                val showDot = displayPosture?.showLowConfidenceDot == true
                val lastStable = displayPosture?.lastStablePosture
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showDot) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(AmberAccent, CircleShape)
                                .semantics { contentDescription = "Low confidence" }
                        )
                    }
                    Text(
                        text = "Now seeing: $nowLabel",
                        modifier = Modifier
                            .weight(1f)
                            .alpha(if (isDimmed) 0.55f else 1.0f),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (displayPosture?.nowSeeingPosture == Posture.UNCLEAR) {
                            AmberAccent
                        } else {
                            TextPrimary
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                    if (showDot) {
                        Text(
                            text = "low confidence",
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberAccent
                        )
                    }
                }
                if (lastStable != null) {
                    Text(
                        text = "Last stable: ${postureDisplayLabel(lastStable)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }

            if (showRecalibrate) {
                OutlinedButton(
                    onClick = onRecalibrateClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.6f))
                ) {
                    Text("Recalibrate camera", color = AmberAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun MonitorActionButtons(
    isPaused: Boolean,
    demoMode: Boolean,
    showSnoozeButtons: Boolean,
    snoozeLimitReached: Boolean,
    snoozedUntilMs: Long?,
    nowMs: Long,
    onManualTurnClick: () -> Unit,
    onPauseResumeClick: () -> Unit,
    onSnoozeMs: (Long) -> Unit,
    onCancelSnooze: () -> Unit
) {
    val shortMs = CareConfig.snoozeShortMs(demoMode)
    val longMs = CareConfig.snoozeLongMs(demoMode)
    val shortLabel = if (demoMode) {
        stringResource(R.string.snooze_btn_seconds, (shortMs / 1_000L).toInt())
    } else {
        stringResource(R.string.snooze_btn_minutes, (shortMs / 60_000L).toInt())
    }
    val longLabel = if (demoMode) {
        stringResource(R.string.snooze_btn_seconds, (longMs / 1_000L).toInt())
    } else {
        stringResource(R.string.snooze_btn_minutes, (longMs / 60_000L).toInt())
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (snoozedUntilMs != null) {
            val remainingMs = (snoozedUntilMs - nowMs).coerceAtLeast(0L)
            val remSec = (remainingMs + 999L) / 1_000L
            val remText = String.format(Locale.US, "%02d:%02d", remSec / 60L, remSec % 60L)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = AmberAccent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, AmberAccent)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${stringResource(R.string.snooze_chip_until, formatClockTime(snoozedUntilMs))} · $remText",
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = AmberAccent,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        onClick = onCancelSnooze,
                        modifier = Modifier.heightIn(min = 40.dp),
                        border = BorderStroke(1.dp, AmberAccent)
                    ) {
                        Text(
                            text = stringResource(R.string.snooze_cancel),
                            color = AmberAccent,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Big pill primary action with brand gradient sweep
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(PrimaryGradient)
                .clickable(onClick = onManualTurnClick)
                .semantics { contentDescription = "I turned them — record a manual turn" },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "I turned them",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp),
                color = DarkInk,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onPauseResumeClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberAccent,
                    contentColor = DarkInk
                )
            ) {
                Text(
                    text = if (isPaused) "Resume" else "Pause",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            if (showSnoozeButtons) {
                OutlinedButton(
                    onClick = { onSnoozeMs(shortMs) },
                    enabled = !snoozeLimitReached,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, StrokeSubtle)
                ) {
                    Text(
                        text = shortLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (snoozeLimitReached) TextSecondary else TextPrimary,
                        maxLines = 1
                    )
                }
                OutlinedButton(
                    onClick = { onSnoozeMs(longMs) },
                    enabled = !snoozeLimitReached,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, StrokeSubtle)
                ) {
                    Text(
                        text = longLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (snoozeLimitReached) TextSecondary else TextPrimary,
                        maxLines = 1
                    )
                }
            }
        }
        if (showSnoozeButtons && snoozeLimitReached) {
            Text(
                text = stringResource(R.string.snooze_limit_reached),
                style = MaterialTheme.typography.labelLarge,
                color = CoralAlert,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmTurnBottomSheet(
    detectedPosture: Posture,
    suggestedSide: Posture? = null,
    onConfirm: (Posture) -> Unit,
    onReject: () -> Unit
) {
    val preferredSide = when {
        detectedPosture == Posture.LEFT_SIDE || detectedPosture == Posture.RIGHT_SIDE -> detectedPosture
        detectedPosture == Posture.SIDE &&
            (suggestedSide == Posture.LEFT_SIDE || suggestedSide == Posture.RIGHT_SIDE) -> suggestedSide
        detectedPosture == Posture.SUPINE -> Posture.SUPINE
        else -> null
    }
    var selectedSide by remember(detectedPosture, preferredSide) {
        mutableStateOf(preferredSide ?: Posture.LEFT_SIDE)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onReject,
        sheetState = sheetState,
        containerColor = SurfaceCard,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Confirm turn",
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Confirming resets the turning clock. Rejecting keeps the current timer running.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TURN_SIDES.forEach { side ->
                    val isSelected = selectedSide == side
                    val isSuggested = preferredSide == side
                    val accent = postureColor(side)
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 120.dp)
                            .clickable { selectedSide = side }
                            .semantics {
                                contentDescription = if (isSuggested) {
                                    "${postureDisplayLabel(side)}, suggested"
                                } else {
                                    postureDisplayLabel(side)
                                }
                            },
                        shape = RoundedCornerShape(20.dp),
                        color = if (isSelected) accent.copy(alpha = 0.22f) else SurfaceElevated,
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) accent else StrokeSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PostureSilhouette(posture = side, tint = accent, size = 50.dp)
                            Text(
                                text = postureDisplayLabel(side),
                                style = MaterialTheme.typography.titleMedium,
                                color = if (isSelected) accent else TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            if (isSuggested) {
                                Text(
                                    text = "Suggested",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = accent,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            } else {
                                Spacer(modifier = Modifier.height(16.dp))
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onReject,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.5.dp, CoralAlert)
                ) {
                    Text("No", color = CoralAlert, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onConfirm(selectedSide) },
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 54.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Mint,
                        contentColor = DarkInk
                    )
                ) {
                    Text("Confirm ${postureDisplayLabel(selectedSide)}", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ManualTurnDialog(
    suggested: Posture?,
    onSelectSide: (Posture) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        shape = RoundedCornerShape(CARD_CORNER),
        title = {
            Text(
                text = "Which position did you turn them to?",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (suggested != null) {
                    Text(
                        text = "Suggested next: ${postureDisplayLabel(suggested)}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = PrimaryEnd
                    )
                }
                TURN_SIDES.forEach { side ->
                    val accent = postureColor(side)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .clickable { onSelectSide(side) },
                        shape = RoundedCornerShape(16.dp),
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.5.dp, accent)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PostureSilhouette(posture = side, tint = accent, size = 44.dp)
                            Text(
                                text = postureDisplayLabel(side),
                                style = MaterialTheme.typography.titleMedium,
                                color = accent,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
                border = BorderStroke(1.dp, StrokeSubtle)
            ) {
                Text("Cancel", color = TextPrimary)
            }
        }
    )
}

@Composable
private fun Level3AlertOverlay(
    patientAlias: String,
    overdueMs: Long,
    demoMode: Boolean,
    snoozeLimitReached: Boolean,
    onTurnedClick: () -> Unit,
    onSnoozeMs: (Long) -> Unit
) {
    val shortMs = CareConfig.snoozeShortMs(demoMode)
    val longMs = CareConfig.snoozeLongMs(demoMode)
    val shortLabel = if (demoMode) {
        stringResource(R.string.snooze_btn_seconds, (shortMs / 1_000L).toInt())
    } else {
        stringResource(R.string.snooze_btn_minutes, (shortMs / 60_000L).toInt())
    }
    val longLabel = if (demoMode) {
        stringResource(R.string.snooze_btn_seconds, (longMs / 1_000L).toInt())
    } else {
        stringResource(R.string.snooze_btn_minutes, (longMs / 60_000L).toInt())
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CoralAlert)
            .safeDrawingPadding()
            .padding(24.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = AppBackground.copy(alpha = 0.22f)
                ) {
                    Text(
                        text = "URGENT ALERT · LEVEL 3",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = AppBackground,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "TURN OVERDUE",
                    fontSize = 36.sp,
                    lineHeight = 42.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppBackground
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = patientAlias,
                    style = MaterialTheme.typography.headlineMedium,
                    color = AppBackground,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "+${formatDurationHms(overdueMs)}",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = 44.sp,
                        lineHeight = 50.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimary
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onTurnedClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AppBackground,
                        contentColor = TextPrimary
                    )
                ) {
                    Text(
                        text = "I turned them",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { onSnoozeMs(shortMs) },
                        enabled = !snoozeLimitReached,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TextPrimary,
                            contentColor = AppBackground
                        )
                    ) {
                        Text(shortLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Button(
                        onClick = { onSnoozeMs(longMs) },
                        enabled = !snoozeLimitReached,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TextPrimary,
                            contentColor = AppBackground
                        )
                    ) {
                        Text(longLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                if (snoozeLimitReached) {
                    Text(
                        text = stringResource(R.string.snooze_limit_reached),
                        style = MaterialTheme.typography.titleMedium,
                        color = AppBackground,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

@Composable
private fun NightDimOverlay(onWake: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onWake
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Text(
            text = "Night mode · Tap anywhere to wake",
            modifier = Modifier
                .safeDrawingPadding()
                .padding(bottom = 24.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = TextPrimary.copy(alpha = 0.50f)
        )
    }
}

fun formatDurationHms(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1_000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}

fun formatClockTime(timeMs: Long): String {
    val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    return formatter.format(Date(timeMs))
}

fun lastTurnSummary(
    careState: CareState,
    events: List<CareEvent>,
    lastTurnFromDb: CareEventEntity? = null
): String {
    if (lastTurnFromDb != null) {
        val label = when (lastTurnFromDb.evidence) {
            Evidence.VERIFIED.name -> "Verified"
            Evidence.CAREGIVER_ONLY.name -> "Caregiver only"
            Evidence.AUTO_DETECTED.name -> "Detected automatically"
            else -> lastTurnFromDb.evidence ?: "Recorded"
        }
        val at = lastTurnFromDb.confirmedAt ?: lastTurnFromDb.detectedAt
        return "Last turn ${formatClockTime(at)} · $label"
    }
    if (careState.type == CareStateType.SETUP) {
        return "Last turn: --"
    }
    val lastResetTurn = events
        .filterIsInstance<CareEvent.TurnRecorded>()
        .lastOrNull {
            it.evidence == Evidence.VERIFIED ||
                it.evidence == Evidence.CAREGIVER_ONLY ||
                it.evidence == Evidence.AUTO_DETECTED
        }

    return if (lastResetTurn != null) {
        val label = when (lastResetTurn.evidence) {
            Evidence.VERIFIED -> "Verified"
            Evidence.CAREGIVER_ONLY -> "Caregiver only"
            Evidence.AUTO_DETECTED -> "Detected automatically"
            else -> lastResetTurn.evidence.name
        }
        "Last turn ${formatClockTime(lastResetTurn.at)} · $label"
    } else {
        "Last turn ${formatClockTime(careState.lastConfirmedAt)} · Session start"
    }
}

fun suggestedNextPosture(currentPosture: Posture, rotationOrder: List<Posture>): Posture? {
    if (rotationOrder.isEmpty()) return null
    val idx = rotationOrder.indexOf(currentPosture)
    return if (idx >= 0) {
        rotationOrder[(idx + 1) % rotationOrder.size]
    } else {
        rotationOrder.first()
    }
}

private fun fakeButtonLabel(posture: Posture): String = when (posture) {
    Posture.SUPINE -> "SUPINE"
    Posture.LEFT_SIDE -> "LEFT"
    Posture.RIGHT_SIDE -> "RIGHT"
    Posture.UNCLEAR -> "UNCLEAR"
    Posture.NO_PERSON -> "NO_PERSON"
    Posture.SIDE -> "SIDE"
}

private val FAKE_TEST_POSTURES = listOf(
    Posture.SUPINE,
    Posture.LEFT_SIDE,
    Posture.RIGHT_SIDE,
    Posture.UNCLEAR,
    Posture.NO_PERSON
)

private val TURN_SIDES = listOf(
    Posture.LEFT_SIDE,
    Posture.SUPINE,
    Posture.RIGHT_SIDE
)
