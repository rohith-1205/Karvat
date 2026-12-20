package karvat.app.debug

import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import karvat.app.camera.CameraConfigStore
import karvat.app.camera.CameraController
import karvat.app.pose.MediaPipePoseEngine
import karvat.app.ui.BedQuadOverlay
import karvat.app.ui.CameraAccessGate
import karvat.app.ui.PoseSkeletonOverlay
import karvat.app.ui.postureColor
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PostureViolet
import karvat.core.model.PoseFrame
import karvat.core.model.Posture
import karvat.core.posture.CameraConfig
import karvat.core.posture.PostureEvaluation
import karvat.core.posture.PosturePipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private const val DATASET_SAMPLE_MS = 500L
private const val COUNTDOWN_SECONDS = 3

private enum class ClipPhase {
    IDLE,
    COUNTDOWN,
    RECORDING
}

/** Debug-only entry point for Dataset Recorder. */
@Composable
fun DatasetRoute(
    configStore: CameraConfigStore,
    onBack: () -> Unit
) {
    CameraAccessGate(onBack = onBack) {
        DatasetScreen(configStore = configStore, onBack = onBack)
    }
}

/**
 * Fast, privacy-preserving volunteer clip recorder.
 * Records ONLY numerical body-frame features and metadata to CSV (never images or pixels).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DatasetScreen(
    configStore: CameraConfigStore,
    onBack: () -> Unit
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

    val savedConfig by configStore.configFlow.collectAsState(initial = CameraConfig())
    val sessionId = remember { DatasetCsvStore.newSessionId() }
    val sessionFile = remember(context, sessionId) {
        DatasetCsvStore.createSessionFile(context, sessionId)
    }
    val beepHelper = remember { BeepHelper() }
    DisposableEffect(beepHelper) {
        onDispose { beepHelper.release() }
    }

    var subjectId by remember { mutableStateOf(DatasetSchema.SUBJECT_IDS.first()) }
    var subjectMenuOpen by remember { mutableStateOf(false) }
    var light by remember { mutableStateOf(LightCondition.NORMAL) }
    var cover by remember { mutableStateOf(CoverCondition.NONE) }
    var placement by remember { mutableStateOf(DatasetSchema.DEFAULT_PLACEMENT) }
    var clipDurationSec by remember { mutableIntStateOf(30) }

    var clipPhase by remember { mutableStateOf(ClipPhase.IDLE) }
    var activeLabel by remember { mutableStateOf<DatasetLabel?>(null) }
    var activeClipId by remember { mutableStateOf<String?>(null) }
    var countdownSec by remember { mutableIntStateOf(0) }
    var clipElapsedMs by remember { mutableLongStateOf(0L) }
    var clipCounter by remember { mutableIntStateOf(0) }
    var showProtocol by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val activeClipRows = remember { mutableStateListOf<DatasetRow>() }
    val recordedClips = remember { mutableStateListOf<RecordedClipMeta>() }

    var latestFrame by remember { mutableStateOf<PoseFrame?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val poseEngine = remember {
        MediaPipePoseEngine(
            context = context,
            useGpu = false,
            onError = { reason -> cameraError = reason }
        )
    }
    val cameraController = remember(poseEngine, configStore) {
        CameraController(context, poseEngine, configStore)
    }
    val previewFrameSize by cameraController.previewFrameSize.collectAsState()
    val posturePipeline = remember { PosturePipeline() }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    val currentConfig by rememberUpdatedState(savedConfig)
    val currentPhase by rememberUpdatedState(clipPhase)
    val currentLabel by rememberUpdatedState(activeLabel)
    val currentClipId by rememberUpdatedState(activeClipId)
    val currentSubject by rememberUpdatedState(subjectId)
    val currentLight by rememberUpdatedState(light)
    val currentCover by rememberUpdatedState(cover)
    val currentPlacement by rememberUpdatedState(placement)

    DisposableEffect(poseEngine, cameraController) {
        poseEngine.start { frame ->
            latestFrame = frame
            if (currentPhase == ClipPhase.RECORDING) {
                val label = currentLabel ?: return@start
                val clipId = currentClipId ?: return@start
                val evaluation = posturePipeline.evaluate(frame, currentConfig)
                val row = DatasetSchema.buildRow(
                    sessionId = sessionId,
                    clipId = clipId,
                    subjectId = currentSubject,
                    label = label,
                    light = currentLight,
                    cover = currentCover,
                    placement = currentPlacement,
                    timestampMs = System.currentTimeMillis(),
                    frame = frame,
                    evaluation = evaluation,
                    config = currentConfig
                )
                activeClipRows.add(row)
            }
        }
        cameraController.setSampleIntervalMs(DATASET_SAMPLE_MS)
        cameraController.bind(lifecycleOwner, previewView) { error ->
            cameraError = error
        }
        onDispose {
            cameraController.release()
            poseEngine.close()
        }
    }

    val liveEvaluation: PostureEvaluation? = remember(latestFrame, savedConfig) {
        latestFrame?.let { posturePipeline.evaluate(it, savedConfig) }
    }

    suspend fun finalizeActiveClip(cancelled: Boolean = false) {
        val label = activeLabel
        val clipId = activeClipId
        val rowsCopy = activeClipRows.toList()
        activeClipRows.clear()
        clipPhase = ClipPhase.IDLE
        activeLabel = null
        activeClipId = null
        clipElapsedMs = 0L

        if (!cancelled && label != null && clipId != null && rowsCopy.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                DatasetCsvStore.appendAndFlushClip(sessionFile, rowsCopy)
            }
            recordedClips.add(
                RecordedClipMeta(
                    clipId = clipId,
                    subjectId = subjectId,
                    label = label,
                    light = light,
                    cover = cover,
                    rowCount = rowsCopy.size
                )
            )
            statusMessage = "Saved $clipId (${label.name}, ${rowsCopy.size} rows)"
            beepHelper.playEndDoubleBeep()
        } else if (cancelled) {
            statusMessage = "Clip cancelled"
        }
    }

    // Drives countdown (3s) and recording timer (default 30s).
    LaunchedEffect(clipPhase, activeClipId) {
        if (clipPhase == ClipPhase.COUNTDOWN) {
            for (sec in COUNTDOWN_SECONDS downTo 1) {
                countdownSec = sec
                beepHelper.playCountdownTick()
                delay(1_000L)
                if (clipPhase != ClipPhase.COUNTDOWN) return@LaunchedEffect
            }
            activeClipRows.clear()
            clipElapsedMs = 0L
            clipPhase = ClipPhase.RECORDING
            beepHelper.playStartBeep()
        } else if (clipPhase == ClipPhase.RECORDING) {
            val totalMs = clipDurationSec * 1_000L
            val stepMs = 100L
            while (clipElapsedMs < totalMs && clipPhase == ClipPhase.RECORDING) {
                delay(stepMs)
                clipElapsedMs = (clipElapsedMs + stepMs).coerceAtMost(totalMs)
            }
            if (clipPhase == ClipPhase.RECORDING) {
                finalizeActiveClip(cancelled = false)
            }
        }
    }

    val startClip: (DatasetLabel) -> Unit = { label ->
        if (clipPhase == ClipPhase.IDLE) {
            clipCounter += 1
            activeClipId = String.format("C%03d", clipCounter)
            activeLabel = label
            statusMessage = null
            clipPhase = ClipPhase.COUNTDOWN
        }
    }

    val rowsByLabel = remember(subjectId, recordedClips.size) {
        DatasetSchema.rowsByLabelForSubject(subjectId, recordedClips)
    }
    val checklist = remember(subjectId, recordedClips.size) {
        DatasetSchema.checklistForSubject(subjectId, recordedClips)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepTeal)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Dataset recorder (DEBUG)",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = sessionFile.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showProtocol = true }) {
                    Text("Protocol")
                }
                OutlinedButton(onClick = onBack) {
                    Text("Back")
                }
            }
        }

        // Camera preview with skeleton, bed ROI, and RuleClassifier sanity badge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
        ) {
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
                modifier = Modifier.fillMaxSize()
            )

            // Live RuleClassifier sanity badge
            val obs = liveEvaluation?.observation
            val posture = obs?.posture ?: Posture.NO_PERSON
            val badgeColor = postureColor(posture)
            val pct = ((obs?.confidence ?: 0f) * 100f).roundToInt()
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                shape = RoundedCornerShape(10.dp),
                color = DeepTeal.copy(alpha = 0.88f),
                border = BorderStroke(1.5.dp, badgeColor)
            ) {
                Text(
                    text = "Rule: ${posture.name} ($pct%) · ${obs?.quality?.name ?: "--"}",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = badgeColor,
                    fontWeight = FontWeight.Bold
                )
            }

            if (clipPhase != ClipPhase.IDLE) {
                ClipProgressOverlay(
                    phase = clipPhase,
                    label = activeLabel,
                    countdownSec = countdownSec,
                    elapsedMs = clipElapsedMs,
                    totalMs = clipDurationSec * 1_000L,
                    rowCount = activeClipRows.size,
                    onStopEarly = {
                        scope.launch {
                            if (clipPhase == ClipPhase.COUNTDOWN) {
                                finalizeActiveClip(cancelled = true)
                            } else {
                                finalizeActiveClip(cancelled = false)
                            }
                        }
                    }
                )
            }
        }

        if (cameraError != null) {
            Text(
                text = "Camera error: $cameraError",
                color = CoralAlert,
                style = MaterialTheme.typography.bodyLarge
            )
        }

        // Metadata selectors: Subject, Light, Cover, Clip length, Placement
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Button(
                            onClick = { if (clipPhase == ClipPhase.IDLE) subjectMenuOpen = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Mint,
                                contentColor = DarkInk
                            )
                        ) {
                            Text("Subject: $subjectId ▾", fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(
                            expanded = subjectMenuOpen,
                            onDismissRequest = { subjectMenuOpen = false }
                        ) {
                            DatasetSchema.SUBJECT_IDS.forEach { id ->
                                DropdownMenuItem(
                                    text = { Text(id) },
                                    onClick = {
                                        subjectId = id
                                        subjectMenuOpen = false
                                    }
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(15, 30, 45).forEach { sec ->
                            val selected = clipDurationSec == sec
                            OutlinedButton(
                                onClick = { if (clipPhase == ClipPhase.IDLE) clipDurationSec = sec },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) AmberAccent else Color.Transparent,
                                    contentColor = if (selected) DarkInk else Color.White
                                )
                            ) {
                                Text("${sec}s", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Light chips
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LightCondition.entries.forEach { item ->
                        SelectorChip(
                            label = "Light: ${item.name}",
                            selected = light == item,
                            enabled = clipPhase == ClipPhase.IDLE,
                            onClick = { light = item }
                        )
                    }
                }

                // Cover chips
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CoverCondition.entries.forEach { item ->
                        SelectorChip(
                            label = "Cover: ${item.name}",
                            selected = cover == item,
                            enabled = clipPhase == ClipPhase.IDLE,
                            onClick = { cover = item }
                        )
                    }
                }

                OutlinedTextField(
                    value = placement,
                    onValueChange = { if (clipPhase == ClipPhase.IDLE) placement = it },
                    label = { Text("Camera placement note") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Big label buttons to start a clip in one tap
        Text(
            text = "Tap a label to start 3s countdown + ${clipDurationSec}s clip (500 ms/sample)",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        DatasetLabel.entries.chunked(2).forEach { rowLabels ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowLabels.forEach { label ->
                    Button(
                        onClick = { startClip(label) },
                        enabled = clipPhase == ClipPhase.IDLE,
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = labelButtonColor(label),
                            contentColor = DarkInk
                        )
                    ) {
                        Text(
                            text = label.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        if (statusMessage != null) {
            Text(
                text = statusMessage!!,
                style = MaterialTheme.typography.bodyLarge,
                color = Mint,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Discard last clip + Share buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val last = recordedClips.lastOrNull()
                    if (clipPhase == ClipPhase.IDLE && last != null) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                DatasetCsvStore.discardClip(sessionFile, last.clipId)
                            }
                            recordedClips.removeAt(recordedClips.lastIndex)
                            statusMessage = "Discarded ${last.clipId} (${last.label.name})"
                        }
                    }
                },
                enabled = clipPhase == ClipPhase.IDLE && recordedClips.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Discard last", color = CoralAlert)
            }
            Button(
                onClick = { DatasetCsvStore.shareSessionFile(context, sessionFile) },
                enabled = clipPhase == ClipPhase.IDLE,
                modifier = Modifier.weight(1f)
            ) {
                Text("Share CSV")
            }
            OutlinedButton(
                onClick = { DatasetCsvStore.shareAllSessions(context) },
                enabled = clipPhase == ClipPhase.IDLE,
                modifier = Modifier.weight(1f)
            ) {
                Text("Share all")
            }
        }

        // Session summary & checklist grid
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Subject $subjectId summary (rows by label)",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DatasetLabel.entries.forEach { label ->
                        Text(
                            text = "${label.name}: ${rowsByLabel[label] ?: 0}",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Protocol checklist ($subjectId)",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAccent,
                    fontWeight = FontWeight.Bold
                )

                checklist.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { item ->
                            val bg = if (item.isDone) Mint.copy(alpha = 0.22f) else DeepTeal
                            val fg = if (item.isDone) Mint else MaterialTheme.colorScheme.onSurfaceVariant
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                color = bg,
                                border = BorderStroke(1.dp, if (item.isDone) Mint else MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = "${if (item.isDone) "✓" else "○"} ${item.title} (${item.recordedClips}/${item.targetClips})",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fg
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (showProtocol) {
        ProtocolHelpDialog(
            datasetDirPath = DatasetCsvStore.datasetsDir(context).absolutePath,
            onDismiss = { showProtocol = false }
        )
    }
}

@Composable
private fun ClipProgressOverlay(
    phase: ClipPhase,
    label: DatasetLabel?,
    countdownSec: Int,
    elapsedMs: Long,
    totalMs: Long,
    rowCount: Int,
    onStopEarly: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (phase == ClipPhase.COUNTDOWN) {
                Text(
                    text = "GET READY: ${label?.name ?: ""}",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAccent,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$countdownSec",
                    fontSize = 56.sp,
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold
                )
            } else {
                val progress = (elapsedMs.toFloat() / totalMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                val remainingSec = ((totalMs - elapsedMs) / 1_000L).coerceAtLeast(0L)
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(92.dp),
                        color = Mint,
                        strokeWidth = 8.dp,
                        trackColor = Color.White.copy(alpha = 0.25f)
                    )
                    Text(
                        text = "${remainingSec}s",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "REC ${label?.name ?: ""} · $rowCount rows",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold
                )
            }

            Button(
                onClick = onStopEarly,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CoralAlert,
                    contentColor = DarkInk
                )
            ) {
                Text("Stop", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun SelectorChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Mint else DeepTeal,
            contentColor = if (selected) DarkInk else Color.White
        )
    ) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ProtocolHelpDialog(
    datasetDirPath: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DeepTeal,
        title = {
            Text(
                text = "Collection protocol",
                style = MaterialTheme.typography.headlineSmall,
                color = Mint,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("1. Keep the exact same phone placement & Bed ROI calibration for all subjects.")
                Text("2. Obtain verbal consent. Use IDs only (S01–S12); never enter names.")
                Text("3. Per subject (~15 clips, ~12 min):")
                Text("   • SUPINE, LEFT, RIGHT × (NORMAL/NONE, DIM/NONE, NORMAL/SHEET)")
                Text("   • 1 BLANKET clip per position (SUPINE, LEFT, RIGHT)")
                Text("   • 1 UNCLEAR_SET (blanket over shoulders, face out of frame, bystander)")
                Text("   • 1 EMPTY_BED clip")
                Text("   • 2 TRANSITION clips (slow turn between positions)")
                Text("4. Small natural movements during a clip are fine and realistic.")
                Text("5. CSVs saved on phone at:\n$datasetDirPath", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Got it")
            }
        }
    )
}

private fun labelButtonColor(label: DatasetLabel): Color = when (label) {
    DatasetLabel.SUPINE -> Mint
    DatasetLabel.LEFT -> PostureViolet
    DatasetLabel.RIGHT -> karvat.app.ui.theme.PosturePink
    DatasetLabel.UNCLEAR_SET -> AmberAccent
    DatasetLabel.EMPTY_BED -> karvat.app.ui.theme.PostureGrey
    DatasetLabel.TRANSITION -> karvat.app.ui.theme.PostureSky
}
