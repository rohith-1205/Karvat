package karvat.app.ui

import android.Manifest
import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import karvat.app.care.MonitorViewModel
import karvat.app.data.CareEventEntity
import karvat.app.data.InputSourceMode
import karvat.app.pose.SelectedModel
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.FakeBannerRed
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PostureGrey
import karvat.app.ui.theme.PostureSky
import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.care.Evidence
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val NIGHT_DIM_DELAY_MS = 30_000L

/** Entry point for MonitorScreen; keeps turning clock & alerts active even if camera permission is missing. */
@Composable
fun MonitorRoute(
    viewModel: MonitorViewModel,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenCalibrate: () -> Unit = {},
    onBackToSetup: () -> Unit
) {
    MonitorScreen(
        viewModel = viewModel,
        onOpenStats = onOpenStats,
        onOpenSettings = onOpenSettings,
        onOpenHistory = onOpenHistory,
        onOpenCalibrate = onOpenCalibrate
    )
}

/** Main bedside turning monitor screen with live posture card, countdown, night mode, and alerts. */
@Composable
fun MonitorScreen(
    viewModel: MonitorViewModel,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenCalibrate: () -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current

    val careState by viewModel.careState.collectAsState()
    val events by viewModel.events.collectAsState()
    val lastTurnFromDb by viewModel.lastTurnFromDb.collectAsState()
    val latestObservation by viewModel.latestObservation.collectAsState()
    val sourceMode by viewModel.sourceMode.collectAsState()
    val plan by viewModel.plan.collectAsState()
    val rotationOrder by viewModel.rotationOrder.collectAsState()
    val isCameraActive by viewModel.isCameraActive.collectAsState()
    val cameraError by viewModel.cameraError.collectAsState()
    val permissionMissing by viewModel.cameraPermissionMissing.collectAsState()
    val fakeSelectedPosture by viewModel.fakeSelectedPosture.collectAsState()
    val selectedModel by viewModel.selectedModel.collectAsState()
    val voiceLanguage by viewModel.voiceLanguage.collectAsState()
    val voiceAvailability by viewModel.voiceAvailability.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onCameraPermissionResult(granted)
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastTouchMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isDimmed by remember { mutableStateOf(false) }
    var showManualSidePicker by remember { mutableStateOf(false) }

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
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MonitorTopBar(
                    stateType = careState.type,
                    patientAlias = plan?.patientAlias ?: "Patient",
                    selectedModel = selectedModel,
                    showCameraActiveDot = sourceMode == InputSourceMode.CAMERA && isCameraActive,
                    showAdjustCamera = sourceMode == InputSourceMode.CAMERA,
                    onOpenStats = onOpenStats,
                    onOpenHistory = onOpenHistory,
                    onOpenSettings = onOpenSettings,
                    onOpenCalibrate = onOpenCalibrate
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

                if (permissionMissing && sourceMode == InputSourceMode.CAMERA) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = CoralAlert.copy(alpha = 0.2f),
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
                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                                style = MaterialTheme.typography.titleMedium,
                                color = CoralAlert,
                                fontWeight = FontWeight.Bold
                            )
                            Button(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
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

                PostureStatusCard(
                    careState = careState,
                    latestObservation = latestObservation,
                    showRecalibrate = sourceMode == InputSourceMode.CAMERA &&
                        (careState.type == CareStateType.VIEW_LOST ||
                            latestObservation?.posture?.isValid == false),
                    onRecalibrateClick = onOpenCalibrate
                )

                CountdownCard(
                    careState = careState,
                    events = events,
                    lastTurnFromDb = lastTurnFromDb,
                    rotationOrder = rotationOrder,
                    nowMs = nowMs
                )

                MonitorActionButtons(
                    isPaused = careState.type == CareStateType.PAUSED,
                    onManualTurnClick = { showManualSidePicker = true },
                    onPauseResumeClick = {
                        if (careState.type == CareStateType.PAUSED) {
                            viewModel.resume()
                        } else {
                            viewModel.pause()
                        }
                    },
                    onSnooze = viewModel::snooze
                )
            }
        }

        if (careState.alertLevel >= 3) {
            Level3AlertOverlay(
                patientAlias = plan?.patientAlias ?: "Patient",
                overdueMs = (nowMs - careState.dueAt).coerceAtLeast(0L),
                onTurnedClick = { showManualSidePicker = true },
                onSnooze = viewModel::snooze
            )
        }

        if (careState.type == CareStateType.CHANGE_DETECTED && careState.detectedPosture != null) {
            ConfirmTurnDialog(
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

        if (isDimmed) {
            NightDimOverlay(onWake = wakeInteraction)
        }
    }
}

@Composable
private fun MonitorTopBar(
    stateType: CareStateType,
    patientAlias: String,
    selectedModel: SelectedModel,
    showCameraActiveDot: Boolean,
    showAdjustCamera: Boolean,
    onOpenStats: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCalibrate: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StateBadge(stateType = stateType)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onOpenStats) {
                    Text("Stats")
                }
                OutlinedButton(onClick = onOpenHistory) {
                    Text("History")
                }
                OutlinedButton(onClick = onOpenSettings) {
                    Text("Settings")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = patientAlias,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, Mint.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = selectedModel.choice.label,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = Mint,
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
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = DarkInk,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showAdjustCamera) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f)),
                        modifier = Modifier.clickable(onClick = onOpenCalibrate)
                    ) {
                        Text(
                            text = "Adjust camera",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = AmberAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (showCameraActiveDot) {
                    PulsingCameraIndicator()
                }
            }
        }
    }
}

@Composable
private fun StateBadge(stateType: CareStateType) {
    val (bg, fg) = when (stateType) {
        CareStateType.MONITORING -> Mint to DarkInk
        CareStateType.DUE -> AmberAccent to DarkInk
        CareStateType.CHANGE_DETECTED -> PostureSky to DarkInk
        CareStateType.VIEW_LOST -> CoralAlert to DarkInk
        CareStateType.PAUSED -> PostureGrey to Color.White
        CareStateType.CALIBRATING -> AmberAccent to DarkInk
        CareStateType.SETUP -> PostureGrey to Color.White
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg
    ) {
        Text(
            text = stateType.name,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium,
            color = fg,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun PulsingCameraIndicator() {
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

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .alpha(dotAlpha)
                .background(Mint, CircleShape)
        )
        Text(
            text = "Camera active · on this phone only",
            style = MaterialTheme.typography.labelLarge,
            color = Mint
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
        shape = RoundedCornerShape(12.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.titleMedium,
            color = contentColor,
            fontWeight = FontWeight.ExtraBold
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
        shape = RoundedCornerShape(16.dp),
        color = FakeBannerRed,
        border = BorderStroke(2.dp, Color.White.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "FAKE INPUT · TESTING MODE",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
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
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) Color.White else DeepTeal,
                            contentColor = if (selected) DarkInk else Color.White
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
private fun PostureStatusCard(
    careState: CareState,
    latestObservation: PostureObservation?,
    showRecalibrate: Boolean = false,
    onRecalibrateClick: () -> Unit = {}
) {
    val shownPosture = latestObservation?.posture ?: careState.currentPosture
    val accent = postureColor(shownPosture)
    val confPct = ((latestObservation?.confidence ?: 0f) * 100f).roundToInt()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(2.5.dp, accent)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "CURRENT OBSERVATION",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent
                ) {
                    Text(
                        text = postureDisplayLabel(shownPosture).uppercase(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        fontSize = 28.sp,
                        lineHeight = 32.sp,
                        color = DarkInk,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Text(
                    text = if (latestObservation != null) "$confPct%" else "--",
                    fontSize = 32.sp,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }

            if (latestObservation != null && !latestObservation.posture.isValid) {
                Text(
                    text = "Reason: ${latestObservation.quality.name}",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAccent,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val confirmedLabel = if (careState.type == CareStateType.SETUP) {
                "Waiting for first valid posture"
            } else {
                "Confirmed position: ${postureDisplayLabel(careState.currentPosture)}"
            }
            Text(
                text = confirmedLabel,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (showRecalibrate) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onRecalibrateClick,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Recalibrate camera", color = AmberAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun CountdownCard(
    careState: CareState,
    events: List<CareEvent>,
    lastTurnFromDb: CareEventEntity?,
    rotationOrder: List<Posture>,
    nowMs: Long
) {
    val countdownColor = when {
        careState.alertLevel >= 3 -> CoralAlert
        careState.type == CareStateType.DUE || careState.alertLevel > 0 -> AmberAccent
        else -> Color.White
    }

    val remainingMs = careState.dueAt - nowMs
    val countdownLine = when {
        careState.type == CareStateType.SETUP -> "Next turn in --:--:--"
        remainingMs > 0L -> "Next turn in ${formatDurationHms(remainingMs)}"
        else -> "Next turn in 00:00:00"
    }

    val timeInPositionMs = if (careState.type == CareStateType.SETUP) {
        0L
    } else {
        (nowMs - careState.lastConfirmedAt).coerceAtLeast(careState.timeInPositionMs)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = countdownLine,
                fontSize = 34.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                color = countdownColor
            )
            if (careState.type != CareStateType.SETUP && remainingMs <= 0L) {
                Text(
                    text = "Overdue by ${formatDurationHms(-remainingMs)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = countdownColor,
                    fontWeight = FontWeight.Bold
                )
            }
            if (careState.snoozedUntil != null && careState.snoozedUntil!! > nowMs) {
                Text(
                    text = "Snoozed until ${formatClockTime(careState.snoozedUntil!!)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAccent
                )
            }
            Text(
                text = "Time in this position: ${formatDurationHms(timeInPositionMs)}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = lastTurnSummary(careState, events, lastTurnFromDb),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val suggested = suggestedNextPosture(careState.currentPosture, rotationOrder)
            if (suggested != null && careState.type != CareStateType.SETUP) {
                Text(
                    text = "Suggested next side: ${postureDisplayLabel(suggested)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun MonitorActionButtons(
    isPaused: Boolean,
    onManualTurnClick: () -> Unit,
    onPauseResumeClick: () -> Unit,
    onSnooze: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = onManualTurnClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Mint,
                contentColor = DarkInk
            )
        ) {
            Text(
                text = "I turned them",
                style = MaterialTheme.typography.titleMedium,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold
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
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberAccent,
                    contentColor = DarkInk
                )
            ) {
                Text(
                    text = if (isPaused) "Resume" else "Pause",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(
                onClick = { onSnooze(5) },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
            ) {
                Text("Snooze 5", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(
                onClick = { onSnooze(10) },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
            ) {
                Text("Snooze 10", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun ConfirmTurnDialog(
    detectedPosture: Posture,
    suggestedSide: Posture? = null,
    onConfirm: (Posture) -> Unit,
    onReject: () -> Unit
) {
    val preferredSide = when {
        detectedPosture == Posture.LEFT_SIDE || detectedPosture == Posture.RIGHT_SIDE -> detectedPosture
        detectedPosture == Posture.SIDE &&
            (suggestedSide == Posture.LEFT_SIDE || suggestedSide == Posture.RIGHT_SIDE) -> suggestedSide
        else -> null
    }
    var showSidePicker by remember(detectedPosture, preferredSide) {
        mutableStateOf(detectedPosture == Posture.SIDE)
    }
    var selectedSide by remember(detectedPosture, preferredSide) {
        mutableStateOf(
            when {
                preferredSide != null -> preferredSide
                detectedPosture == Posture.SUPINE -> Posture.SUPINE
                else -> Posture.LEFT_SIDE
            }
        )
    }

    val promptPosture = preferredSide ?: detectedPosture
    AlertDialog(
        onDismissRequest = {},
        containerColor = DeepTeal,
        title = {
            Text(
                text = "Did you turn them to the ${sidePhrase(promptPosture)}?",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Confirming resets the turning clock. Rejecting keeps the current timer running.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (showSidePicker) {
                    Text(
                        text = "Select position:",
                        style = MaterialTheme.typography.labelLarge,
                        color = Mint
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TURN_SIDES.forEach { side ->
                            val isSelected = selectedSide == side
                            Button(
                                onClick = { selectedSide = side },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSelected) postureColor(side) else MaterialTheme.colorScheme.surface,
                                    contentColor = if (isSelected) DarkInk else Color.White
                                )
                            ) {
                                Text(postureDisplayLabel(side), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { showSidePicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Wrong side? Pick Left / Back / Right")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedSide) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Mint,
                    contentColor = DarkInk
                )
            ) {
                Text("Yes", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onReject) {
                Text("No", color = CoralAlert, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun ManualTurnDialog(
    suggested: Posture?,
    onSelectSide: (Posture) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DeepTeal,
        title = {
            Text(
                text = "Which position did you turn them to?",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (suggested != null) {
                    Text(
                        text = "Suggested next: ${postureDisplayLabel(suggested)}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Mint
                    )
                }
                TURN_SIDES.forEach { side ->
                    Button(
                        onClick = { onSelectSide(side) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = postureColor(side),
                            contentColor = DarkInk
                        )
                    ) {
                        Text(
                            text = postureDisplayLabel(side),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun Level3AlertOverlay(
    patientAlias: String,
    overdueMs: Long,
    onTurnedClick: () -> Unit,
    onSnooze: (Int) -> Unit
) {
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
                Text(
                    text = "TURN OVERDUE",
                    fontSize = 40.sp,
                    lineHeight = 46.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = DarkInk
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = patientAlias,
                    style = MaterialTheme.typography.headlineMedium,
                    color = DarkInk,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "+${formatDurationHms(overdueMs)}",
                    fontSize = 48.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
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
                        .height(68.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeepTeal,
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = "I turned them",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { onSnooze(5) },
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = DarkInk
                        )
                    ) {
                        Text("Snooze 5m", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { onSnooze(10) },
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = DarkInk
                        )
                    ) {
                        Text("Snooze 10m", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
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
            color = Color.White.copy(alpha = 0.45f)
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
            else -> lastTurnFromDb.evidence ?: "Recorded"
        }
        val at = lastTurnFromDb.confirmedAt ?: lastTurnFromDb.detectedAt
        return "Last turn at ${formatClockTime(at)} ($label)"
    }
    if (careState.type == CareStateType.SETUP) {
        return "Last turn: --"
    }
    val lastResetTurn = events
        .filterIsInstance<CareEvent.TurnRecorded>()
        .lastOrNull { it.evidence == Evidence.VERIFIED || it.evidence == Evidence.CAREGIVER_ONLY }

    return if (lastResetTurn != null) {
        val label = when (lastResetTurn.evidence) {
            Evidence.VERIFIED -> "Verified"
            Evidence.CAREGIVER_ONLY -> "Caregiver only"
            else -> lastResetTurn.evidence.name
        }
        "Last turn at ${formatClockTime(lastResetTurn.at)} ($label)"
    } else {
        "Last turn at ${formatClockTime(careState.lastConfirmedAt)} (Session start)"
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

private fun sidePhrase(posture: Posture): String = when (posture) {
    Posture.LEFT_SIDE -> "LEFT side"
    Posture.RIGHT_SIDE -> "RIGHT side"
    Posture.SUPINE -> "Back"
    Posture.SIDE -> "side"
    else -> postureDisplayLabel(posture)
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
