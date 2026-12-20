package karvat.app.ui

import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import karvat.app.camera.CameraConfigStore
import karvat.app.camera.CameraController
import karvat.app.data.AppPreferences
import karvat.app.data.AppPreferencesStore
import karvat.app.pose.MediaPipePoseEngine
import karvat.app.pose.PostureModelLoader
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.Mint
import karvat.core.Config
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.model.Quality
import karvat.core.posture.CameraConfig
import karvat.core.posture.Features
import karvat.core.posture.LrClassifier
import karvat.core.posture.PostureEvaluation
import karvat.core.posture.PosturePipeline
import karvat.core.posture.RuleClassifier
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Entry point for Pose Debug: handles camera permission explanation before opening the live view. */
@Composable
fun DebugPoseRoute(
    configStore: CameraConfigStore,
    preferencesStore: AppPreferencesStore? = null,
    onBack: () -> Unit
) {
    CameraAccessGate(onBack = onBack) {
        DebugPoseScreen(
            configStore = configStore,
            preferencesStore = preferencesStore,
            onBack = onBack
        )
    }
}

/** Full-screen live camera preview with skeleton, bed ROI, live posture card, and observable GPU toggle. */
@Composable
fun DebugPoseScreen(
    configStore: CameraConfigStore,
    preferencesStore: AppPreferencesStore? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    // Keep the screen awake while debugging at the bedside.
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    val savedConfig by configStore.configFlow.collectAsState(initial = CameraConfig())
    val prefsState = preferencesStore?.preferencesFlow?.collectAsState(initial = AppPreferences())
    val persistedGpuError = prefsState?.value?.gpuBlockedMessage

    var useGpu by remember { mutableStateOf(false) }
    var sampleIntervalMs by remember { mutableLongStateOf(Config.SAMPLE_MS_DEMO) }
    var latestFrame by remember { mutableStateOf<PoseFrame?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var showFeatures by remember { mutableStateOf(false) }
    val recentInferenceMs = remember { mutableStateListOf<Int>() }

    val poseEngine = remember {
        MediaPipePoseEngine(
            context = context,
            useGpu = false,
            onGpuFallback = { reason ->
                useGpu = false
                if (preferencesStore != null) {
                    scope.launch { preferencesStore.recordGpuFailure(reason) }
                }
            },
            onError = { reason -> cameraError = reason }
        )
    }
    val requestedBackend by poseEngine.requestedBackendFlow.collectAsState()
    val activeBackend by poseEngine.activeBackendFlow.collectAsState()
    val lastGpuError by poseEngine.lastGpuErrorFlow.collectAsState()

    val cameraController = remember(poseEngine, configStore) {
        CameraController(context, poseEngine, configStore)
    }
    val previewFrameSize by cameraController.previewFrameSize.collectAsState()
    val loadedModelState = remember(context) { PostureModelLoader.loadFromAssets(context) }
    val rulePipeline = remember { PosturePipeline(RuleClassifier()) }
    val lrPipeline = remember(loadedModelState) {
        loadedModelState.model?.let { PosturePipeline(LrClassifier(it)) }
    }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    DisposableEffect(poseEngine, cameraController) {
        poseEngine.start { frame ->
            latestFrame = frame
            recentInferenceMs.add(frame.inferenceMs)
            if (recentInferenceMs.size > 30) {
                recentInferenceMs.removeAt(0)
            }
        }
        cameraController.setSampleIntervalMs(sampleIntervalMs)
        cameraController.bind(lifecycleOwner, previewView) { error ->
            cameraError = error
        }
        onDispose {
            cameraController.release()
            poseEngine.close()
        }
    }

    val ruleEvaluation = remember(latestFrame, savedConfig) {
        latestFrame?.let { frame -> rulePipeline.evaluate(frame, savedConfig) }
    }
    val lrEvaluation = remember(latestFrame, savedConfig, lrPipeline) {
        val pipeline = lrPipeline ?: return@remember null
        latestFrame?.let { frame -> pipeline.evaluate(frame, savedConfig) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        BedQuadOverlay(
            bedQuad = savedConfig.bedQuad,
            extraRotationDegrees = savedConfig.extraRotationDeg,
            frameWidth = previewFrameSize.first,
            frameHeight = previewFrameSize.second,
            modifier = Modifier.fillMaxSize()
        )

        PoseSkeletonOverlay(
            poses = latestFrame?.poses.orEmpty(),
            extraRotationDegrees = savedConfig.extraRotationDeg,
            frameWidth = previewFrameSize.first,
            frameHeight = previewFrameSize.second,
            pickedPoseIndex = ruleEvaluation?.pickedPoseIndex,
            patientPosture = ruleEvaluation?.observation?.posture ?: Posture.NO_PERSON,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LivePostureCard(
                    ruleEvaluation = ruleEvaluation,
                    lrEvaluation = lrEvaluation,
                    lrWarning = loadedModelState.warningMessage,
                    frame = latestFrame,
                    medianInferenceMs = medianOf(recentInferenceMs),
                    requestedBackend = requestedBackend,
                    activeBackend = activeBackend,
                    gpuError = lastGpuError ?: persistedGpuError,
                    sampleIntervalMs = sampleIntervalMs,
                    savedConfig = savedConfig,
                    cameraError = cameraError
                )

                CollapsibleFeaturePanel(
                    features = ruleEvaluation?.features,
                    expanded = showFeatures,
                    onToggle = { showFeatures = !showFeatures }
                )
            }

            ControlBar(
                requestedBackend = requestedBackend,
                activeBackend = activeBackend,
                sampleIntervalMs = sampleIntervalMs,
                reportLeftRight = savedConfig.reportLeftRight,
                onToggleBackend = {
                    val nextGpu = !useGpu
                    latestFrame = null
                    recentInferenceMs.clear()
                    val switched = poseEngine.switchBackend(nextGpu)
                    useGpu = nextGpu && switched
                },
                onToggleSampleRate = {
                    sampleIntervalMs = if (sampleIntervalMs == Config.SAMPLE_MS_DEMO) {
                        Config.SAMPLE_MS_CARE
                    } else {
                        Config.SAMPLE_MS_DEMO
                    }
                    cameraController.setSampleIntervalMs(sampleIntervalMs)
                },
                onToggleLeftRight = {
                    scope.launch {
                        configStore.save(savedConfig.copy(reportLeftRight = !savedConfig.reportLeftRight))
                    }
                },
                onBack = onBack
            )
        }
    }
}

@Composable
private fun LivePostureCard(
    ruleEvaluation: PostureEvaluation?,
    lrEvaluation: PostureEvaluation?,
    lrWarning: String?,
    frame: PoseFrame?,
    medianInferenceMs: Int,
    requestedBackend: String,
    activeBackend: String,
    gpuError: String?,
    sampleIntervalMs: Long,
    savedConfig: CameraConfig,
    cameraError: String?
) {
    val obs = ruleEvaluation?.observation
    val posture = obs?.posture ?: Posture.NO_PERSON
    val quality = obs?.quality ?: Quality.NO_PERSON
    val confidencePct = ((obs?.confidence ?: 0f) * 100f).roundToInt()
    val accent = postureColor(posture)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = DeepTeal.copy(alpha = 0.90f),
        border = BorderStroke(2.dp, accent)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ClassifierOutputBadge(
                    title = if (savedConfig.supineNormalRef != null) "Rules v1 (3D)" else "Rules v0 (2D)",
                    posture = posture,
                    confidencePct = confidencePct,
                    quality = quality,
                    modifier = Modifier.weight(1f)
                )
                if (lrEvaluation != null) {
                    val lrObs = lrEvaluation.observation
                    ClassifierOutputBadge(
                        title = "LR v1",
                        posture = lrObs.posture,
                        confidencePct = (lrObs.confidence * 100f).roundToInt(),
                        quality = lrObs.quality,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f))
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "LR v1",
                                style = MaterialTheme.typography.labelLarge,
                                color = AmberAccent,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = lrWarning ?: "Unavailable",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Requested: $requestedBackend · Active: $activeBackend · ${frame?.inferenceMs ?: 0} ms (med30: $medianInferenceMs ms) · Poses: ${frame?.poses?.size ?: 0}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Sample: ${sampleIntervalMs} ms · Rot: ${savedConfig.extraRotationDeg}° · L/R: ${if (savedConfig.reportLeftRight) "ON" else "OFF"}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Side-by-side raw vs stabilized diagnostics (Part D).
            if (ruleEvaluation != null) {
                Spacer(modifier = Modifier.height(6.dp))
                val rawRollText = ruleEvaluation.rawRollDeg?.let { "${it.roundToInt()}°" } ?: "--"
                val medoidText = ruleEvaluation.medoidRollDeg?.let { "${it.roundToInt()}°" } ?: "--"
                val stdText = ruleEvaluation.circularStdDeg?.let { "${"%.1f".format(it)}°" } ?: "--"
                val visPresText = ruleEvaluation.coreMinVisPres?.let { "%.2f".format(it) } ?: "--"
                Text(
                    text = "Raw (raw): ${ruleEvaluation.rawPosture?.name ?: "--"} ($rawRollText)  |  Smoothed: ${ruleEvaluation.smoothedPosture?.name ?: "--"}",
                    style = MaterialTheme.typography.labelLarge,
                    color = Mint,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Medoid: $medoidText · StdDev: $stdText · Buf: ${ruleEvaluation.bufferSize}/5 · Invalid: ${ruleEvaluation.consecutiveInvalid} · Min(v,p): $visPresText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
                val refDistParts = buildList {
                    ruleEvaluation.distSupineDeg?.let { add("B:${it.roundToInt()}°") }
                    ruleEvaluation.distLeftDeg?.let { add("L:${it.roundToInt()}°") }
                    ruleEvaluation.distRightDeg?.let { add("R:${it.roundToInt()}°") }
                }.joinToString(" ")
                val flipLabel = if (ruleEvaluation.normalFlipped) "yes" else "no"
                val headVisText = "%.2f".format(ruleEvaluation.headVisPres)
                Text(
                    text = "Nearest: ${ruleEvaluation.nearestRefName ?: "--"} ${if (refDistParts.isNotEmpty()) "($refDistParts)" else ""} · normalFlipped: $flipLabel · headVis: $headVisText",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ruleEvaluation.normalFlipped) AmberAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
                if (ruleEvaluation.unclearReason != null) {
                    Text(
                        text = "UNCLEAR reason: ${ruleEvaluation.unclearReason}",
                        style = MaterialTheme.typography.labelLarge,
                        color = AmberAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (gpuError != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = gpuError,
                    style = MaterialTheme.typography.bodyLarge,
                    color = AmberAccent,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (cameraError != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = cameraError,
                    style = MaterialTheme.typography.bodyLarge,
                    color = CoralAlert
                )
            }
        }
    }
}

@Composable
private fun ClassifierOutputBadge(
    title: String,
    posture: Posture,
    confidencePct: Int,
    quality: Quality,
    modifier: Modifier = Modifier
) {
    val badgeColor = postureColor(posture)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = badgeColor.copy(alpha = 0.16f),
        border = BorderStroke(1.5.dp, badgeColor)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$confidencePct%",
                    style = MaterialTheme.typography.titleMedium,
                    color = badgeColor,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Text(
                text = posture.name,
                style = MaterialTheme.typography.titleMedium,
                color = badgeColor,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = quality.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CollapsibleFeaturePanel(
    features: Features?,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = DeepTeal.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (expanded) "Features (15) ▴" else "Features (15) ▾",
                    style = MaterialTheme.typography.labelLarge,
                    color = Mint,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = features?.let {
                        val rollPart = if (it.hasRoll) "roll=${it.rollDeg.roundToInt()}° · " else ""
                        "${rollPart}f15=${"%.2f".format(it.perpShoulderWidth)} · torso=${"%.2f".format(it.torsoLen)}"
                    } ?: "No person features",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    val values = features?.toArray15()
                    val pairs = FEATURE_LABELS.mapIndexed { index, name ->
                        val formatted = values?.let { "%.3f".format(it[index]) } ?: "--"
                        "f${index + 1} $name" to formatted
                    }
                    pairs.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowItems.forEach { (label, value) ->
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = value,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlBar(
    requestedBackend: String,
    activeBackend: String,
    sampleIntervalMs: Long,
    reportLeftRight: Boolean,
    onToggleBackend: () -> Unit,
    onToggleSampleRate: () -> Unit,
    onToggleLeftRight: () -> Unit,
    onBack: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onToggleLeftRight,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (reportLeftRight) Mint else AmberAccent,
                    contentColor = DarkInk
                )
            ) {
                Text(if (reportLeftRight) "L/R: ON" else "L/R: OFF")
            }
            Button(
                onClick = onToggleBackend,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (activeBackend == MediaPipePoseEngine.BACKEND_GPU) Mint else AmberAccent,
                    contentColor = DarkInk
                )
            ) {
                Text("Req: $requestedBackend · Act: $activeBackend")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onToggleSampleRate,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (sampleIntervalMs == Config.SAMPLE_MS_DEMO) "Demo (1s)" else "Care (5s)")
            }
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.weight(1f)
            ) {
                Text("Back", color = Color.White)
            }
        }
    }
}

private fun medianOf(values: List<Int>): Int {
    if (values.isEmpty()) return 0
    val sorted = values.sorted()
    return sorted[sorted.size / 2]
}

private val FEATURE_LABELS = listOf(
    "shWidth",
    "hipWidth",
    "noseOff",
    "earVis",
    "eyeVis",
    "shVis",
    "hipVis",
    "shOrd",
    "hipOrd",
    "coreVis",
    "faceVis",
    "angle°",
    "roll°",
    "|roll°|",
    "perpSh"
)
