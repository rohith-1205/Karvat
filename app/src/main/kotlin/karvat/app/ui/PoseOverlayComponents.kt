package karvat.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import karvat.app.camera.CameraConfigStore
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PostureGrey
import karvat.app.ui.theme.PosturePink
import karvat.app.ui.theme.PostureSky
import karvat.app.ui.theme.PostureTeal
import karvat.app.ui.theme.PostureViolet
import karvat.core.model.Landmark
import karvat.core.model.Posture
import karvat.core.posture.BedRoi
import karvat.core.posture.PostureConfig

/** Normalized [0..1] rectangle in camera-preview coordinates. */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/** Shared camera-permission wrapper used by both calibration and pose debug screens. */
@Composable
fun CameraAccessGate(
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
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
        content()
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

/** Draws detected MediaPipe pose skeletons aligned with the unrotated PreviewView. */
@Composable
fun PoseSkeletonOverlay(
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
                    color = jointVisibilityColor(lm.visibility),
                    radius = jointRadius,
                    center = Offset(point.first * size.width, point.second * size.height)
                )
            }
        }
    }
}

/** Draws a read-only dashed bed ROI outline over the live camera preview. */
@Composable
fun BedRoiOverlay(
    bedRoi: BedRoi,
    extraRotationDegrees: Int,
    modifier: Modifier = Modifier,
    borderColor: Color = Mint
) {
    val rect = remember(bedRoi, extraRotationDegrees) {
        bedRoiToPreviewRect(bedRoi, extraRotationDegrees)
    }
    Canvas(modifier = modifier) {
        val leftPx = rect.left * size.width
        val topPx = rect.top * size.height
        val widthPx = (rect.right - rect.left) * size.width
        val heightPx = (rect.bottom - rect.top) * size.height

        drawRect(
            color = borderColor.copy(alpha = 0.08f),
            topLeft = Offset(leftPx, topPx),
            size = Size(widthPx, heightPx)
        )
        drawRect(
            color = borderColor,
            topLeft = Offset(leftPx, topPx),
            size = Size(widthPx, heightPx),
            style = Stroke(
                width = 4f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
            )
        )
    }
}

/** Maps a [Posture] to its distinct HUD accent color. */
fun postureColor(posture: Posture): Color = when (posture) {
    Posture.SUPINE -> PostureTeal
    Posture.LEFT_SIDE -> PostureViolet
    Posture.RIGHT_SIDE -> PosturePink
    Posture.SIDE -> PostureSky
    Posture.UNCLEAR -> AmberAccent
    Posture.NO_PERSON -> PostureGrey
}

/** Maps core visibility to mint (>= 0.7), amber (0.5..0.7), or coral (< 0.5). */
fun coreVisibilityColor(coreVis: Float): Color = when {
    coreVis >= PostureConfig.GOOD_CORE_VIS -> Mint
    coreVis >= PostureConfig.MIN_CORE_VIS -> AmberAccent
    else -> CoralAlert
}

private fun jointVisibilityColor(visibility: Float): Color = when {
    visibility > PostureConfig.GOOD_CORE_VIS -> Mint
    visibility >= PostureConfig.MIN_CORE_VIS -> AmberAccent
    else -> CoralAlert
}

/** Inverse of CameraController's clockwise frame rotation: maps MediaPipe coords -> PreviewView coords. */
fun unrotatePoint(x: Float, y: Float, extraRotationDegrees: Int): Pair<Float, Float> =
    when (CameraConfigStore.normalizeRotationDegrees(extraRotationDegrees)) {
        90 -> y to (1f - x)
        180 -> (1f - x) to (1f - y)
        270 -> (1f - y) to x
        else -> x to y
    }

/** Forward clockwise rotation matching CameraController: maps PreviewView coords -> MediaPipe coords. */
fun rotatePoint(x: Float, y: Float, extraRotationDegrees: Int): Pair<Float, Float> =
    when (CameraConfigStore.normalizeRotationDegrees(extraRotationDegrees)) {
        90 -> (1f - y) to x
        180 -> (1f - x) to (1f - y)
        270 -> y to (1f - x)
        else -> x to y
    }

fun bedRoiToPreviewRect(bedRoi: BedRoi, extraRotationDegrees: Int): NormalizedRect {
    val p1 = unrotatePoint(bedRoi.left, bedRoi.top, extraRotationDegrees)
    val p2 = unrotatePoint(bedRoi.right, bedRoi.bottom, extraRotationDegrees)
    return NormalizedRect(
        left = minOf(p1.first, p2.first).coerceIn(0f, 1f),
        top = minOf(p1.second, p2.second).coerceIn(0f, 1f),
        right = maxOf(p1.first, p2.first).coerceIn(0f, 1f),
        bottom = maxOf(p1.second, p2.second).coerceIn(0f, 1f)
    )
}

fun previewRectToBedRoi(rect: NormalizedRect, extraRotationDegrees: Int): BedRoi {
    val p1 = rotatePoint(rect.left, rect.top, extraRotationDegrees)
    val p2 = rotatePoint(rect.right, rect.bottom, extraRotationDegrees)
    return BedRoi(
        left = minOf(p1.first, p2.first).coerceIn(0f, 1f),
        top = minOf(p1.second, p2.second).coerceIn(0f, 1f),
        right = maxOf(p1.first, p2.first).coerceIn(0f, 1f),
        bottom = maxOf(p1.second, p2.second).coerceIn(0f, 1f)
    )
}

private val POSE_CONNECTIONS = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
    11 to 23, 12 to 24, 23 to 24,
    23 to 25, 25 to 27, 24 to 26, 26 to 28,
    27 to 29, 29 to 31, 28 to 30, 30 to 32
)
