package karvat.app.ui

import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import karvat.app.camera.CameraConfigStore
import karvat.app.camera.CameraController
import karvat.app.pose.MediaPipePoseEngine
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.Mint
import karvat.core.Config
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import android.view.HapticFeedbackConstants
import karvat.core.posture.BedQuad
import karvat.core.posture.BedQuadDragMath
import karvat.core.posture.BedQuadGrab
import karvat.core.posture.CameraConfig
import karvat.core.posture.FittedRect
import karvat.core.posture.FrameMapping
import karvat.core.posture.LeftSideCalibrationCheck
import karvat.core.posture.PersonPicker
import karvat.core.posture.PoseLandmarkIndex
import karvat.core.posture.PostureConfig
import karvat.core.posture.PostureEvaluation
import karvat.core.posture.PosturePipeline
import karvat.core.posture.TorsoOrientation
import karvat.core.posture.Vec3
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class CalibrationStep(val number: Int, val title: String) {
    PLACE_PHONE(1, "Place the phone"),
    MARK_BED(2, "Mark the bed"),
    CAPTURE_BACK(3, "Lie on your BACK"),
    CHECK_LEFT(4, "Turn onto your LEFT side")
}

/** Entry point for bedside calibration: handles camera permission before opening the wizard. */
@Composable
fun CalibrateRoute(
    configStore: CameraConfigStore,
    runningClockDueAtMs: Long? = null,
    startAtBackReference: Boolean = false,
    onCalibrationChanged: () -> Unit = {},
    onBack: () -> Unit,
    onSaved: () -> Unit = onBack
) {
    CameraAccessGate(onBack = onBack) {
        CalibrateScreen(
            configStore = configStore,
            runningClockDueAtMs = runningClockDueAtMs,
            startAtBackReference = startAtBackReference,
            onCalibrationChanged = onCalibrationChanged,
            onBack = onBack,
            onSaved = onSaved
        )
    }
}

/** Four-step bedside calibration screen: phone placement/rotation, bed ROI, back reference, and left check. */
@Composable
fun CalibrateScreen(
    configStore: CameraConfigStore,
    runningClockDueAtMs: Long? = null,
    startAtBackReference: Boolean = false,
    onCalibrationChanged: () -> Unit = {},
    onBack: () -> Unit,
    onSaved: () -> Unit = onBack
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    var step by remember(startAtBackReference) {
        mutableStateOf(
            if (startAtBackReference) CalibrationStep.CAPTURE_BACK else CalibrationStep.PLACE_PHONE
        )
    }
    var draftConfig by remember { mutableStateOf(CameraConfig()) }
    var previewQuad by remember { mutableStateOf(BedQuad.DEFAULT_CALIBRATION) }
    var latestFrame by remember { mutableStateOf<PoseFrame?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isCapturingBack by remember { mutableStateOf(false) }
    var captureProgress by remember { mutableStateOf(0f) }
    var captureSamples by remember { mutableStateOf<List<Vec3>>(emptyList()) }
    var captureStatus by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val latestFrameState by rememberUpdatedState(latestFrame)
    val draftConfigState by rememberUpdatedState(draftConfig)
    val posturePipeline = remember { PosturePipeline() }
    val leftSideCheck = remember { LeftSideCalibrationCheck() }

    if (runningClockDueAtMs != null) {
        LaunchedEffect(runningClockDueAtMs) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000L)
            }
        }
    }

    // Averages chest normals over ~3 seconds while the patient lies on their back.
    LaunchedEffect(isCapturingBack) {
        if (!isCapturingBack) return@LaunchedEffect
        val collected = mutableListOf<Vec3>()
        val stepDelayMs = 150L
        val totalSteps = (PostureConfig.CALIBRATION_CAPTURE_MS / stepDelayMs).toInt().coerceAtLeast(1)
        captureStatus = "Hold still on your back..."
        for (tick in 1..totalSteps) {
            val frame = latestFrameState
            val worldPose = frame?.let { f ->
                val pickedIdx = PersonPicker.pickIndex(f.poses, draftConfigState.bedQuad, f.worldPoses)
                pickedIdx?.let { f.worldPoses.getOrNull(it) }
            }
            if (worldPose != null && TorsoOrientation.hasUsableVisibility(worldPose)) {
                TorsoOrientation.chestNormal(worldPose)?.let { collected.add(it) }
            }
            captureSamples = collected.toList()
            captureProgress = tick.toFloat() / totalSteps.toFloat()
            delay(stepDelayMs)
        }
        val avg = TorsoOrientation.averageNormals(collected)
        if (avg != null) {
            draftConfig = draftConfig.copy(supineNormalRef = avg)
            posturePipeline.onCalibrationChanged()
            leftSideCheck.reset()
            onCalibrationChanged()
            captureStatus = "Captured (${collected.size} frames)"
        } else {
            captureStatus = "Could not see torso — try again or Skip for 2D fallback"
        }
        isCapturingBack = false
    }

    val poseEngine = remember {
        MediaPipePoseEngine(
            context = context,
            useGpu = false,
            onError = { reason -> cameraError = reason }
        )
    }
    val cameraController = remember(poseEngine) { CameraController(context, poseEngine) }
    val previewFrameSize by cameraController.previewFrameSize.collectAsState()
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    LaunchedEffect(configStore) {
        val loaded = configStore.load()
        draftConfig = loaded
        cameraController.setExtraRotationDegrees(loaded.extraRotationDeg)
        previewQuad = initialPreviewQuadFor(loaded)
    }

    DisposableEffect(poseEngine, cameraController) {
        poseEngine.start { frame -> latestFrame = frame }
        cameraController.setSampleIntervalMs(Config.SAMPLE_MS_DEMO)
        cameraController.setExtraRotationDegrees(draftConfig.extraRotationDeg)
        cameraController.bind(lifecycleOwner, previewView) { error ->
            cameraError = error
        }
        onDispose {
            cameraController.release()
            poseEngine.close()
        }
    }

    val coreVis = remember(latestFrame) { bestCoreVisibility(latestFrame) }
    val sideEvaluation = remember(latestFrame, draftConfig) {
        latestFrame?.let { frame ->
            // Force left/right labels during calibration so the caregiver can verify sideSign.
            posturePipeline.evaluate(frame, draftConfig.copy(reportLeftRight = true))
        }
    }

    // Feed each fresh monotonic frame into LeftSideCalibrationCheck while on Step 4.
    LaunchedEffect(step, latestFrame) {
        if (step != CalibrationStep.CHECK_LEFT) {
            leftSideCheck.reset()
            return@LaunchedEffect
        }
        val frame = latestFrame ?: return@LaunchedEffect
        val eval = sideEvaluation
        val roll = eval?.features?.takeIf { it.hasRoll }?.rollDeg
        val minVisPres = eval?.coreMinVisPres ?: 0f
        leftSideCheck.offer(rollDeg = roll, coreMinVisPres = minVisPres, monotonicTimeMs = frame.timeMs)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        PoseSkeletonOverlay(
            poses = latestFrame?.poses.orEmpty(),
            extraRotationDegrees = draftConfig.extraRotationDeg,
            frameWidth = previewFrameSize.first,
            frameHeight = previewFrameSize.second,
            pickedPoseIndex = sideEvaluation?.pickedPoseIndex,
            patientPosture = sideEvaluation?.observation?.posture ?: Posture.NO_PERSON,
            modifier = Modifier.fillMaxSize()
        )

        when (step) {
            CalibrationStep.PLACE_PHONE -> Unit
            CalibrationStep.MARK_BED -> {
                BedQuadEditorOverlay(
                    quad = previewQuad,
                    frameWidth = previewFrameSize.first,
                    frameHeight = previewFrameSize.second,
                    onQuadChange = { updated ->
                        previewQuad = updated
                        draftConfig = draftConfig.copy(
                            bedQuad = FrameMapping.previewQuadToBedQuad(updated, draftConfig.extraRotationDeg)
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            CalibrationStep.CAPTURE_BACK,
            CalibrationStep.CHECK_LEFT -> {
                BedQuadOverlay(
                    bedQuad = draftConfig.bedQuad,
                    extraRotationDegrees = draftConfig.extraRotationDeg,
                    frameWidth = previewFrameSize.first,
                    frameHeight = previewFrameSize.second,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (runningClockDueAtMs != null) {
                    val remaining = (runningClockDueAtMs - nowMs).coerceAtLeast(0L)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = AmberAccent
                    ) {
                        Text(
                            text = "Turning clock still running · next turn in ${formatDurationMmSs(remaining)}",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                            color = DarkInk,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                CalibrationHeaderCard(
                    step = step,
                    coreVis = coreVis,
                    sideEvaluation = sideEvaluation,
                    cameraError = cameraError,
                    extraRotationDeg = draftConfig.extraRotationDeg,
                    hasSupineRef = draftConfig.supineNormalRef != null,
                    isCapturingBack = isCapturingBack,
                    captureProgress = captureProgress,
                    captureStatus = captureStatus
                )
            }

            CalibrationControls(
                step = step,
                draftConfig = draftConfig,
                isSaving = isSaving,
                isCapturingBack = isCapturingBack,
                onRotate = {
                    val nextRotation = (draftConfig.extraRotationDeg + 90) % 360
                    cameraController.setExtraRotationDegrees(nextRotation)
                    draftConfig = draftConfig.copy(
                        extraRotationDeg = nextRotation,
                        bedQuad = FrameMapping.previewQuadToBedQuad(previewQuad, nextRotation)
                    )
                },
                onResetBed = {
                    val resetQuad = BedQuad.DEFAULT_CALIBRATION
                    previewQuad = resetQuad
                    draftConfig = draftConfig.copy(
                        bedQuad = FrameMapping.previewQuadToBedQuad(resetQuad, draftConfig.extraRotationDeg)
                    )
                },
                onCaptureBack = {
                    captureProgress = 0f
                    captureSamples = emptyList()
                    isCapturingBack = true
                },
                onCheckLeftSide = {
                    val nowMono = latestFrame?.timeMs ?: 0L
                    val result = leftSideCheck.evaluate(nowMono)
                    val suggestedSign = result.suggestedSideSign
                    if (result.accepted && suggestedSign != null) {
                        draftConfig = draftConfig.copy(sideSign = suggestedSign)
                        posturePipeline.onCalibrationChanged()
                        onCalibrationChanged()
                    }
                    captureStatus = result.message
                },
                onFlipSide = {
                    draftConfig = draftConfig.copy(sideSign = -draftConfig.sideSign)
                    posturePipeline.onCalibrationChanged()
                    leftSideCheck.reset()
                    onCalibrationChanged()
                    captureStatus = "Swapped left/right (${if (draftConfig.sideSign > 0) "+1" else "-1"})"
                },
                onToggleReportLeftRight = { enabled ->
                    draftConfig = draftConfig.copy(reportLeftRight = enabled)
                },
                onNext = {
                    step = when (step) {
                        CalibrationStep.PLACE_PHONE -> {
                            draftConfig = draftConfig.copy(
                                bedQuad = FrameMapping.previewQuadToBedQuad(previewQuad, draftConfig.extraRotationDeg)
                            )
                            CalibrationStep.MARK_BED
                        }
                        CalibrationStep.MARK_BED -> {
                            captureStatus = null
                            CalibrationStep.CAPTURE_BACK
                        }
                        CalibrationStep.CAPTURE_BACK -> {
                            isCapturingBack = false
                            captureStatus = null
                            CalibrationStep.CHECK_LEFT
                        }
                        CalibrationStep.CHECK_LEFT -> CalibrationStep.CHECK_LEFT
                    }
                },
                onPrevious = {
                    isCapturingBack = false
                    captureStatus = null
                    when (step) {
                        CalibrationStep.PLACE_PHONE -> onBack()
                        CalibrationStep.MARK_BED -> step = CalibrationStep.PLACE_PHONE
                        CalibrationStep.CAPTURE_BACK -> step = CalibrationStep.MARK_BED
                        CalibrationStep.CHECK_LEFT -> step = CalibrationStep.CAPTURE_BACK
                    }
                },
                onSave = {
                    if (!isSaving) {
                        isSaving = true
                        scope.launch {
                            configStore.save(draftConfig)
                            posturePipeline.onCalibrationChanged()
                            onCalibrationChanged()
                            isSaving = false
                            onSaved()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun CalibrationHeaderCard(
    step: CalibrationStep,
    coreVis: Float,
    sideEvaluation: PostureEvaluation?,
    cameraError: String?,
    extraRotationDeg: Int,
    hasSupineRef: Boolean,
    isCapturingBack: Boolean,
    captureProgress: Float,
    captureStatus: String?
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = DeepTeal.copy(alpha = 0.90f),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Step ${step.number} of 4 · ${step.title}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = "Rot ${extraRotationDeg}°",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            when (step) {
                CalibrationStep.PLACE_PHONE -> VisibilityMeterSection(coreVis = coreVis)
                CalibrationStep.MARK_BED -> {
                    Text(
                        text = "Drag the 4 mint corners to cover the bed, or drag inside to move it. People outside this box are ignored.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                CalibrationStep.CAPTURE_BACK -> CaptureBackHeaderSection(
                    hasSupineRef = hasSupineRef,
                    isCapturingBack = isCapturingBack,
                    captureProgress = captureProgress,
                    captureStatus = captureStatus,
                    sideEvaluation = sideEvaluation
                )
                CalibrationStep.CHECK_LEFT -> SideCheckHeaderSection(
                    sideEvaluation = sideEvaluation,
                    hasSupineRef = hasSupineRef,
                    statusNote = captureStatus
                )
            }

            if (cameraError != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Camera error: $cameraError",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun CaptureBackHeaderSection(
    hasSupineRef: Boolean,
    isCapturingBack: Boolean,
    captureProgress: Float,
    captureStatus: String?,
    sideEvaluation: PostureEvaluation?
) {
    Text(
        text = "Have the person lie flat on their BACK, then tap Capture to save the 3D supine reference.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface
    )
    if (isCapturingBack) {
        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { captureProgress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = Mint,
            trackColor = Color.White.copy(alpha = 0.16f)
        )
    }
    if (captureStatus != null) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = captureStatus,
            style = MaterialTheme.typography.labelLarge,
            color = if (hasSupineRef) Mint else AmberAccent,
            fontWeight = FontWeight.Bold
        )
    } else if (hasSupineRef) {
        val roll = sideEvaluation?.features?.takeIf { it.hasRoll }?.rollDeg
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (roll != null) {
                "3D reference saved · live roll: ${roll.roundToInt()}°"
            } else {
                "3D reference saved"
            },
            style = MaterialTheme.typography.labelLarge,
            color = Mint,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun VisibilityMeterSection(coreVis: Float) {
    val meterColor = coreVisibilityColor(coreVis)
    val pct = (coreVis * 100f).roundToInt().coerceIn(0, 100)
    val label = when {
        coreVis >= PostureConfig.GOOD_CORE_VIS -> "Good view"
        coreVis >= PostureConfig.MIN_CORE_VIS -> "Fair · adjust angle or lighting"
        else -> "Too low · aim at shoulders & hips"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Visibility",
            modifier = Modifier.weight(0.45f).padding(end = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "$pct% · $label",
            modifier = Modifier.weight(0.55f),
            style = MaterialTheme.typography.titleMedium,
            color = meterColor,
            fontWeight = FontWeight.Bold
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    LinearProgressIndicator(
        progress = { coreVis.coerceIn(0f, 1f) },
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(RoundedCornerShape(999.dp)),
        color = meterColor,
        trackColor = Color.White.copy(alpha = 0.16f)
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = "Best: phone at the foot of the bed, raised, looking up along the body.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SideCheckHeaderSection(
    sideEvaluation: PostureEvaluation?,
    hasSupineRef: Boolean,
    statusNote: String?
) {
    val observation = sideEvaluation?.observation
    val features = sideEvaluation?.features
    val rawGuess = observation?.suggestedSide ?: observation?.posture ?: Posture.NO_PERSON
    val badgeColor = postureColor(rawGuess)
    val confPct = ((observation?.confidence ?: 0f) * 100f).roundToInt()
    val rollText = if (features != null && features.hasRoll) {
        "${features.rollDeg.roundToInt()}°"
    } else {
        "2D fallback"
    }

    Text(
        text = if (hasSupineRef) {
            "Turn onto your LEFT side, then tap Check to set side sign"
        } else {
            "Lie on your LEFT side (2D mode — no 3D reference saved)"
        },
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
        fontWeight = FontWeight.Bold
    )
    Spacer(modifier = Modifier.height(8.dp))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = badgeColor.copy(alpha = 0.22f),
        border = BorderStroke(1.5.dp, badgeColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${rawGuess.name} · roll $rollText",
                style = MaterialTheme.typography.titleMedium,
                color = badgeColor,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Text(
                text = if (observation != null) "$confPct% (${observation.quality.name})" else "--",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
    if (statusNote != null) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = statusNote,
            style = MaterialTheme.typography.labelLarge,
            color = Mint,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun CalibrationControls(
    step: CalibrationStep,
    draftConfig: CameraConfig,
    isSaving: Boolean,
    isCapturingBack: Boolean,
    onRotate: () -> Unit,
    onResetBed: () -> Unit,
    onCaptureBack: () -> Unit,
    onCheckLeftSide: () -> Unit,
    onFlipSide: () -> Unit,
    onToggleReportLeftRight: (Boolean) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSave: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (step) {
            CalibrationStep.PLACE_PHONE -> {
                Button(
                    onClick = onRotate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberAccent,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = "Rotate 90° (${draftConfig.extraRotationDeg}°)",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
            CalibrationStep.MARK_BED -> {
                OutlinedButton(
                    onClick = onResetBed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Reset shape", color = Color.White)
                }
            }
            CalibrationStep.CAPTURE_BACK -> {
                Button(
                    onClick = onCaptureBack,
                    enabled = !isCapturingBack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberAccent,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = if (isCapturingBack) "Capturing (3 s)..." else "Capture back (3 s)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            CalibrationStep.CHECK_LEFT -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = DeepTeal.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Report Left / Right side",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Switch(
                            checked = draftConfig.reportLeftRight,
                            onCheckedChange = onToggleReportLeftRight
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onCheckLeftSide,
                        modifier = Modifier
                            .weight(1.2f)
                            .height(54.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberAccent,
                            contentColor = DarkInk
                        )
                    ) {
                        Text(
                            text = "Check left side",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = onFlipSide,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                    ) {
                        Text(
                            text = "Swap left/right",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    text = "Only if LEFT shows as RIGHT",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onPrevious,
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
            ) {
                Text(
                    text = if (step == CalibrationStep.PLACE_PHONE) "Cancel" else "Back",
                    color = Color.White
                )
            }
            if (step == CalibrationStep.CHECK_LEFT) {
                Button(
                    onClick = onSave,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Mint,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = if (isSaving) "Saving..." else "Save",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            } else {
                Button(
                    onClick = onNext,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Mint,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = if (step == CalibrationStep.CAPTURE_BACK && draftConfig.supineNormalRef == null) {
                            "Skip"
                        } else {
                            "Next"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun BedQuadEditorOverlay(
    quad: BedQuad,
    frameWidth: Int,
    frameHeight: Int,
    onQuadChange: (BedQuad) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentQuad by rememberUpdatedState(quad)
    val currentFrameW by rememberUpdatedState(frameWidth)
    val currentFrameH by rememberUpdatedState(frameHeight)
    val currentOnQuadChange by rememberUpdatedState(onQuadChange)
    val view = LocalView.current
    val density = LocalDensity.current
    // 40 dp hit-test radius around each 16 dp visible dot (48+ dp effective touch target).
    val touchRadiusPx = with(density) { 40.dp.toPx() }
    val handleRadiusPx = with(density) { 8.dp.toPx() }
    val touchRingRadiusPx = with(density) { 24.dp.toPx() }

    var activeGrab by remember { mutableStateOf<BedQuadGrab?>(null) }
    var lastMoveBlocked by remember { mutableStateOf(false) }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { startOffset ->
                    val fitted = FrameMapping.fittedImageRect(
                        size.width.toFloat(),
                        size.height.toFloat(),
                        currentFrameW,
                        currentFrameH
                    )
                    val grab = BedQuadDragMath.beginGrab(
                        quad = currentQuad,
                        pointerX = startOffset.x,
                        pointerY = startOffset.y,
                        fitted = fitted,
                        touchRadiusPx = touchRadiusPx
                    )
                    activeGrab = grab
                    lastMoveBlocked = false
                    if (grab != null) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                },
                onDragEnd = {
                    if (activeGrab != null) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    activeGrab = null
                    lastMoveBlocked = false
                },
                onDragCancel = {
                    activeGrab = null
                    lastMoveBlocked = false
                },
                onDrag = { change, _ ->
                    val grab = activeGrab ?: return@detectDragGestures
                    change.consume()
                    val fitted = FrameMapping.fittedImageRect(
                        size.width.toFloat(),
                        size.height.toFloat(),
                        currentFrameW,
                        currentFrameH
                    )
                    val result = BedQuadDragMath.updateDrag(
                        grab = grab,
                        lastValidQuad = currentQuad,
                        pointerX = change.position.x,
                        pointerY = change.position.y,
                        fitted = fitted
                    )
                    if (result.blocked) {
                        if (!lastMoveBlocked) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        lastMoveBlocked = true
                    } else {
                        lastMoveBlocked = false
                        currentOnQuadChange(result.quad)
                    }
                }
            )
        }
    ) {
        val fitted = FrameMapping.fittedImageRect(size.width, size.height, frameWidth, frameHeight)
        val screenCorners = quad.corners.map { c ->
            Offset(
                x = fitted.left + c.x * fitted.width,
                y = fitted.top + c.y * fitted.height
            )
        }
        val path = Path().apply {
            moveTo(screenCorners[0].x, screenCorners[0].y)
            lineTo(screenCorners[1].x, screenCorners[1].y)
            lineTo(screenCorners[2].x, screenCorners[2].y)
            lineTo(screenCorners[3].x, screenCorners[3].y)
            close()
        }

        drawPath(path = path, color = Mint.copy(alpha = 0.14f))
        drawPath(path = path, color = Mint, style = Stroke(width = 5f))

        screenCorners.forEach { corner ->
            // Subtle 48 dp halo indicates the generous touch target around each 16 dp dot.
            drawCircle(
                color = Mint.copy(alpha = 0.18f),
                radius = touchRingRadiusPx,
                center = corner
            )
            drawCircle(
                color = DarkInk,
                radius = handleRadiusPx + 3f,
                center = corner
            )
            drawCircle(
                color = Mint,
                radius = handleRadiusPx,
                center = corner
            )
        }
    }
}

private fun initialPreviewQuadFor(config: CameraConfig): BedQuad {
    if (config.bedQuad == BedQuad.FULL_FRAME || !config.bedQuad.isValid()) {
        return BedQuad.DEFAULT_CALIBRATION
    }
    return FrameMapping.bedQuadToPreviewQuad(config.bedQuad, config.extraRotationDeg)
}

private fun bestCoreVisibility(frame: PoseFrame?): Float {
    val poses = frame?.poses.orEmpty()
    return poses
        .filter { it.size >= PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS }
        .maxOfOrNull { PersonPicker.meanCoreVisibility(it) }
        ?: 0f
}

private fun formatDurationMmSs(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
