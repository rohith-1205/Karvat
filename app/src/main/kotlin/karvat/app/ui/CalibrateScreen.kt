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
import androidx.compose.runtime.getValue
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
import karvat.core.posture.BedRoi
import karvat.core.posture.CameraConfig
import karvat.core.posture.PersonPicker
import karvat.core.posture.PoseLandmarkIndex
import karvat.core.posture.PostureConfig
import karvat.core.posture.PostureEvaluation
import karvat.core.posture.PosturePipeline
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class CalibrationStep(val number: Int, val title: String) {
    PLACE_PHONE(1, "Place the phone"),
    MARK_BED(2, "Mark the bed"),
    SIDE_CHECK(3, "Side check")
}

private enum class DragTarget {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    INSIDE
}

/** Entry point for bedside calibration: handles camera permission before opening the wizard. */
@Composable
fun CalibrateRoute(
    configStore: CameraConfigStore,
    onBack: () -> Unit,
    onSaved: () -> Unit = onBack
) {
    CameraAccessGate(onBack = onBack) {
        CalibrateScreen(configStore = configStore, onBack = onBack, onSaved = onSaved)
    }
}

/** Three-step bedside calibration screen: phone placement/rotation, bed ROI, and side check. */
@Composable
fun CalibrateScreen(
    configStore: CameraConfigStore,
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

    var step by remember { mutableStateOf(CalibrationStep.PLACE_PHONE) }
    var draftConfig by remember { mutableStateOf(CameraConfig()) }
    var previewRect by remember { mutableStateOf(NormalizedRect(0.12f, 0.12f, 0.88f, 0.88f)) }
    var latestFrame by remember { mutableStateOf<PoseFrame?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val poseEngine = remember { MediaPipePoseEngine(context, useGpu = false) }
    val cameraController = remember(poseEngine) { CameraController(context, poseEngine) }
    val posturePipeline = remember { PosturePipeline() }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    LaunchedEffect(configStore) {
        val loaded = configStore.load()
        draftConfig = loaded
        cameraController.setExtraRotationDegrees(loaded.extraRotationDeg)
        previewRect = initialPreviewRectFor(loaded)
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
            // Force left/right labels during Step 3 so the caregiver can verify sideSign.
            posturePipeline.evaluate(frame, draftConfig.copy(reportLeftRight = true))
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        PoseSkeletonOverlay(
            poses = latestFrame?.poses.orEmpty(),
            extraRotationDegrees = draftConfig.extraRotationDeg,
            modifier = Modifier.fillMaxSize()
        )

        when (step) {
            CalibrationStep.PLACE_PHONE -> Unit
            CalibrationStep.MARK_BED -> {
                BedRoiEditorOverlay(
                    rect = previewRect,
                    onRectChange = { updated ->
                        previewRect = updated
                        draftConfig = draftConfig.copy(
                            bedRoi = previewRectToBedRoi(updated, draftConfig.extraRotationDeg)
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            CalibrationStep.SIDE_CHECK -> {
                BedRoiOverlay(
                    bedRoi = draftConfig.bedRoi,
                    extraRotationDegrees = draftConfig.extraRotationDeg,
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
            CalibrationHeaderCard(
                step = step,
                coreVis = coreVis,
                sideEvaluation = sideEvaluation,
                cameraError = cameraError,
                extraRotationDeg = draftConfig.extraRotationDeg
            )

            CalibrationControls(
                step = step,
                draftConfig = draftConfig,
                isSaving = isSaving,
                onRotate = {
                    val nextRotation = (draftConfig.extraRotationDeg + 90) % 360
                    cameraController.setExtraRotationDegrees(nextRotation)
                    draftConfig = draftConfig.copy(
                        extraRotationDeg = nextRotation,
                        bedRoi = previewRectToBedRoi(previewRect, nextRotation)
                    )
                },
                onResetBed = {
                    val resetRect = NormalizedRect(0.12f, 0.12f, 0.88f, 0.88f)
                    previewRect = resetRect
                    draftConfig = draftConfig.copy(
                        bedRoi = previewRectToBedRoi(resetRect, draftConfig.extraRotationDeg)
                    )
                },
                onFlipSide = {
                    draftConfig = draftConfig.copy(sideSign = -draftConfig.sideSign)
                },
                onToggleReportLeftRight = { enabled ->
                    draftConfig = draftConfig.copy(reportLeftRight = enabled)
                },
                onNext = {
                    step = when (step) {
                        CalibrationStep.PLACE_PHONE -> {
                            draftConfig = draftConfig.copy(
                                bedRoi = previewRectToBedRoi(previewRect, draftConfig.extraRotationDeg)
                            )
                            CalibrationStep.MARK_BED
                        }
                        CalibrationStep.MARK_BED -> CalibrationStep.SIDE_CHECK
                        CalibrationStep.SIDE_CHECK -> CalibrationStep.SIDE_CHECK
                    }
                },
                onPrevious = {
                    when (step) {
                        CalibrationStep.PLACE_PHONE -> onBack()
                        CalibrationStep.MARK_BED -> step = CalibrationStep.PLACE_PHONE
                        CalibrationStep.SIDE_CHECK -> step = CalibrationStep.MARK_BED
                    }
                },
                onSave = {
                    if (!isSaving) {
                        isSaving = true
                        scope.launch {
                            configStore.save(draftConfig)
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
    extraRotationDeg: Int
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
                    text = "Step ${step.number} of 3 · ${step.title}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold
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
                        text = "Drag the 4 mint corners to cover the bed. People outside this box are ignored.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                CalibrationStep.SIDE_CHECK -> SideCheckHeaderSection(sideEvaluation = sideEvaluation)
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
            text = "Visibility (coreVis)",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "$pct% · $label",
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
}

@Composable
private fun SideCheckHeaderSection(sideEvaluation: PostureEvaluation?) {
    val observation = sideEvaluation?.observation
    val detectedPosture = observation?.posture ?: Posture.NO_PERSON
    val badgeColor = postureColor(detectedPosture)
    val confPct = ((observation?.confidence ?: 0f) * 100f).roundToInt()

    Text(
        text = "Lie on your LEFT side",
        style = MaterialTheme.typography.headlineSmall,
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
                text = "Detected: ${detectedPosture.name}",
                style = MaterialTheme.typography.titleMedium,
                color = badgeColor,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (observation != null) "$confPct% (${observation.quality.name})" else "--",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun CalibrationControls(
    step: CalibrationStep,
    draftConfig: CameraConfig,
    isSaving: Boolean,
    onRotate: () -> Unit,
    onResetBed: () -> Unit,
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
                    Text("Reset rectangle", color = Color.White)
                }
            }
            CalibrationStep.SIDE_CHECK -> {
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
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = draftConfig.reportLeftRight,
                            onCheckedChange = onToggleReportLeftRight
                        )
                    }
                }
                Button(
                    onClick = onFlipSide,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberAccent,
                        contentColor = DarkInk
                    )
                ) {
                    val signLabel = if (draftConfig.sideSign > 0) "+1" else "-1"
                    Text(
                        text = "Flip side (sideSign: $signLabel)",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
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
            if (step == CalibrationStep.SIDE_CHECK) {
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
                        text = "Next",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun BedRoiEditorOverlay(
    rect: NormalizedRect,
    onRectChange: (NormalizedRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentRect by rememberUpdatedState(rect)
    val currentOnRectChange by rememberUpdatedState(onRectChange)
    val touchRadiusPx = with(LocalDensity.current) { 44.dp.toPx() }
    val handleRadiusPx = with(LocalDensity.current) { 14.dp.toPx() }

    var activeTarget by remember { mutableStateOf<DragTarget?>(null) }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { startOffset ->
                    activeTarget = findDragTarget(
                        offset = startOffset,
                        rect = currentRect,
                        width = size.width.toFloat(),
                        height = size.height.toFloat(),
                        touchRadiusPx = touchRadiusPx
                    )
                },
                onDragEnd = { activeTarget = null },
                onDragCancel = { activeTarget = null },
                onDrag = { change, dragAmount ->
                    val target = activeTarget ?: return@detectDragGestures
                    change.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    currentOnRectChange(
                        applyRectDrag(
                            rect = currentRect,
                            target = target,
                            dx = dragAmount.x / w,
                            dy = dragAmount.y / h
                        )
                    )
                }
            )
        }
    ) {
        val leftPx = rect.left * size.width
        val topPx = rect.top * size.height
        val rightPx = rect.right * size.width
        val bottomPx = rect.bottom * size.height

        drawRect(
            color = Mint.copy(alpha = 0.14f),
            topLeft = Offset(leftPx, topPx),
            size = Size(rightPx - leftPx, bottomPx - topPx)
        )
        drawRect(
            color = Mint,
            topLeft = Offset(leftPx, topPx),
            size = Size(rightPx - leftPx, bottomPx - topPx),
            style = Stroke(width = 5f)
        )

        val corners = listOf(
            Offset(leftPx, topPx),
            Offset(rightPx, topPx),
            Offset(leftPx, bottomPx),
            Offset(rightPx, bottomPx)
        )
        corners.forEach { corner ->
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

private fun initialPreviewRectFor(config: CameraConfig): NormalizedRect {
    if (config.bedRoi == BedRoi()) {
        return NormalizedRect(0.12f, 0.12f, 0.88f, 0.88f)
    }
    return bedRoiToPreviewRect(config.bedRoi, config.extraRotationDeg)
}

private fun bestCoreVisibility(frame: PoseFrame?): Float {
    val poses = frame?.poses.orEmpty()
    return poses
        .filter { it.size >= PoseLandmarkIndex.MIN_REQUIRED_LANDMARKS }
        .maxOfOrNull { PersonPicker.meanCoreVisibility(it) }
        ?: 0f
}

private fun findDragTarget(
    offset: Offset,
    rect: NormalizedRect,
    width: Float,
    height: Float,
    touchRadiusPx: Float
): DragTarget? {
    val corners = listOf(
        DragTarget.TOP_LEFT to Offset(rect.left * width, rect.top * height),
        DragTarget.TOP_RIGHT to Offset(rect.right * width, rect.top * height),
        DragTarget.BOTTOM_LEFT to Offset(rect.left * width, rect.bottom * height),
        DragTarget.BOTTOM_RIGHT to Offset(rect.right * width, rect.bottom * height)
    )
    val nearest = corners.minByOrNull { (_, pos) ->
        hypot(offset.x - pos.x, offset.y - pos.y)
    }
    if (nearest != null && hypot(offset.x - nearest.second.x, offset.y - nearest.second.y) <= touchRadiusPx) {
        return nearest.first
    }
    val inside = offset.x in (rect.left * width)..(rect.right * width) &&
        offset.y in (rect.top * height)..(rect.bottom * height)
    return if (inside) DragTarget.INSIDE else null
}

private fun applyRectDrag(
    rect: NormalizedRect,
    target: DragTarget,
    dx: Float,
    dy: Float
): NormalizedRect {
    val minSpan = 0.15f
    return when (target) {
        DragTarget.TOP_LEFT -> rect.copy(
            left = (rect.left + dx).coerceIn(0f, rect.right - minSpan),
            top = (rect.top + dy).coerceIn(0f, rect.bottom - minSpan)
        )
        DragTarget.TOP_RIGHT -> rect.copy(
            right = (rect.right + dx).coerceIn(rect.left + minSpan, 1f),
            top = (rect.top + dy).coerceIn(0f, rect.bottom - minSpan)
        )
        DragTarget.BOTTOM_LEFT -> rect.copy(
            left = (rect.left + dx).coerceIn(0f, rect.right - minSpan),
            bottom = (rect.bottom + dy).coerceIn(rect.top + minSpan, 1f)
        )
        DragTarget.BOTTOM_RIGHT -> rect.copy(
            right = (rect.right + dx).coerceIn(rect.left + minSpan, 1f),
            bottom = (rect.bottom + dy).coerceIn(rect.top + minSpan, 1f)
        )
        DragTarget.INSIDE -> {
            val w = rect.right - rect.left
            val h = rect.bottom - rect.top
            val newLeft = (rect.left + dx).coerceIn(0f, 1f - w)
            val newTop = (rect.top + dy).coerceIn(0f, 1f - h)
            NormalizedRect(
                left = newLeft,
                top = newTop,
                right = newLeft + w,
                bottom = newTop + h
            )
        }
    }
}
