package karvat.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import karvat.app.camera.CameraController
import karvat.app.pose.MediaPipePoseEngine
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.Mint
import karvat.core.Config
import karvat.core.model.Landmark
import karvat.core.model.PoseFrame

/** Entry point for Pose Debug: handles camera permission explanation before opening the live view. */
@Composable
fun DebugPoseRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        permissionDenied = !granted
    }

    if (hasPermission) {
        DebugPoseScreen(onBack = onBack)
    } else {
        CameraPermissionScreen(
            denied = permissionDenied,
            onRequestPermission = { launcher.launch(Manifest.permission.CAMERA) },
            onBack = onBack
        )
    }
}

@Composable
private fun CameraPermissionScreen(
    denied: Boolean,
    onRequestPermission: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Camera access",
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Karvat uses the camera only on this phone. Nothing is recorded or uploaded.",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (denied) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Camera permission was denied. You can grant it below or enable it in Android Settings.",
                style = MaterialTheme.typography.bodyLarge,
                color = CoralAlert
            )
        }
        Spacer(modifier = Modifier.height(28.dp))
        Button(
            onClick = onRequestPermission,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = if (denied) "Try again" else "Allow camera")
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Back")
        }
    }
}

/** Full-screen live camera preview with skeleton overlay, HUD card, and debug controls. */
@Composable
fun DebugPoseScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current

    // Keep the screen awake while debugging at the bedside.
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    var useGpu by remember { mutableStateOf(false) }
    var extraRotation by remember { mutableIntStateOf(0) }
    var sampleIntervalMs by remember { mutableLongStateOf(Config.SAMPLE_MS_DEMO) }
    var latestFrame by remember { mutableStateOf<PoseFrame?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val recentInferenceMs = remember { mutableStateListOf<Int>() }

    val poseEngine = remember(useGpu) { MediaPipePoseEngine(context, useGpu = useGpu) }
    val cameraController = remember(poseEngine) { CameraController(context, poseEngine) }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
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
        cameraController.setExtraRotationDegrees(extraRotation)
        cameraController.setSampleIntervalMs(sampleIntervalMs)
        cameraController.bind(lifecycleOwner, previewView) { error ->
            cameraError = error
        }
        onDispose {
            cameraController.release()
            poseEngine.close()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        PoseSkeletonOverlay(
            poses = latestFrame?.poses.orEmpty(),
            extraRotationDegrees = extraRotation,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            HudCard(
                frame = latestFrame,
                medianInferenceMs = medianOf(recentInferenceMs),
                backend = latestFrame?.backend ?: poseEngine.backend,
                sampleIntervalMs = sampleIntervalMs,
                extraRotation = extraRotation,
                cameraError = cameraError
            )

            ControlBar(
                extraRotation = extraRotation,
                useGpu = useGpu,
                sampleIntervalMs = sampleIntervalMs,
                onRotate = {
                    extraRotation = (extraRotation + 90) % 360
                    cameraController.setExtraRotationDegrees(extraRotation)
                },
                onToggleBackend = { useGpu = !useGpu },
                onToggleSampleRate = {
                    sampleIntervalMs = if (sampleIntervalMs == Config.SAMPLE_MS_DEMO) {
                        Config.SAMPLE_MS_CARE
                    } else {
                        Config.SAMPLE_MS_DEMO
                    }
                    cameraController.setSampleIntervalMs(sampleIntervalMs)
                },
                onBack = onBack
            )
        }
    }
}

@Composable
private fun HudCard(
    frame: PoseFrame?,
    medianInferenceMs: Int,
    backend: String,
    sampleIntervalMs: Long,
    extraRotation: Int,
    cameraError: String?
) {
    val poses = frame?.poses.orEmpty()
    val torsoVisibility = poses.firstOrNull()?.let { meanTorsoVisibility(it) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = DeepTeal.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Backend: $backend",
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Poses: ${poses.size}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Inference: ${frame?.inferenceMs ?: 0} ms (median30: $medianInferenceMs ms)",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Shoulders+Hips vis: ${torsoVisibility?.let { "%.2f".format(it) } ?: "--"} · Sample: ${sampleIntervalMs} ms · Rot: ${extraRotation}°",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (cameraError != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Camera error: $cameraError",
                    style = MaterialTheme.typography.bodyLarge,
                    color = CoralAlert
                )
            }
        }
    }
}

@Composable
private fun ControlBar(
    extraRotation: Int,
    useGpu: Boolean,
    sampleIntervalMs: Long,
    onRotate: () -> Unit,
    onToggleBackend: () -> Unit,
    onToggleSampleRate: () -> Unit,
    onBack: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onRotate,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = AmberAccent)
            ) {
                Text("Rotate 90° ($extraRotation°)")
            }
            Button(
                onClick = onToggleBackend,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Mint)
            ) {
                Text(if (useGpu) "GPU" else "CPU")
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

@Composable
private fun PoseSkeletonOverlay(
    poses: List<List<Landmark>>,
    extraRotationDegrees: Int,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        poses.forEachIndexed { poseIndex, landmarks ->
            val strokeWidth = if (poseIndex == 0) 8f else 4f
            val jointRadius = if (poseIndex == 0) 11f else 7f

            POSE_CONNECTIONS.forEach { (startIdx, endIdx) ->
                if (startIdx < landmarks.size && endIdx < landmarks.size) {
                    val start = unrotatePoint(landmarks[startIdx].x, landmarks[startIdx].y, extraRotationDegrees)
                    val end = unrotatePoint(landmarks[endIdx].x, landmarks[endIdx].y, extraRotationDegrees)
                    drawLine(
                        color = Color.White.copy(alpha = if (poseIndex == 0) 0.9f else 0.6f),
                        start = Offset(start.first * size.width, start.second * size.height),
                        end = Offset(end.first * size.width, end.second * size.height),
                        strokeWidth = strokeWidth
                    )
                }
            }

            landmarks.forEach { lm ->
                val point = unrotatePoint(lm.x, lm.y, extraRotationDegrees)
                drawCircle(
                    color = visibilityColor(lm.visibility),
                    radius = jointRadius,
                    center = Offset(point.first * size.width, point.second * size.height)
                )
            }
        }
    }
}

private fun visibilityColor(visibility: Float): Color = when {
    visibility > 0.7f -> Mint
    visibility >= 0.5f -> AmberAccent
    else -> CoralAlert
}

private fun unrotatePoint(x: Float, y: Float, extraRotationDegrees: Int): Pair<Float, Float> =
    when (((extraRotationDegrees % 360) + 360) % 360) {
        90 -> y to (1f - x)
        180 -> (1f - x) to (1f - y)
        270 -> (1f - y) to x
        else -> x to y
    }

private fun meanTorsoVisibility(landmarks: List<Landmark>): Float? {
    val indices = listOf(11, 12, 23, 24)
    if (landmarks.size <= 24) return null
    return indices.map { landmarks[it].visibility }.average().toFloat()
}

private fun medianOf(values: List<Int>): Int {
    if (values.isEmpty()) return 0
    val sorted = values.sorted()
    return sorted[sorted.size / 2]
}

private val POSE_CONNECTIONS = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
    11 to 23, 12 to 24, 23 to 24,
    23 to 25, 25 to 27, 24 to 26, 26 to 28,
    27 to 29, 29 to 31, 28 to 30, 30 to 32
)
