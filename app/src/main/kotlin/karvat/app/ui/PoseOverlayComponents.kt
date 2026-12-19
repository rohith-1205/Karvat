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
import karvat.core.posture.FrameMapping
import karvat.core.posture.PostureConfig

/** Normalized [0..1] rectangle in fitted preview-image coordinates. */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/** Shared camera-permission wrapper used by calibration, dataset, and pose debug screens. */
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

/** Draws detected MediaPipe pose skeletons aligned with the FIT_CENTER PreviewView image rect. */
@Composable
fun PoseSkeletonOverlay(
    poses: List<List<Landmark>>,
    extraRotationDegrees: Int,
    frameWidth: Int = 480,
    frameHeight: Int = 640,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val fittedRect = FrameMapping.fittedImageRect(
            viewWidth = size.width,
            viewHeight = size.height,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )
        poses.forEachIndexed { poseIndex, landmarks ->
            val strokeWidth = if (poseIndex == 0) 8f else 4f
            val jointRadius = if (poseIndex == 0) 11f else 7f

            POSE_CONNECTIONS.forEach { (startIdx, endIdx) ->
                if (startIdx < landmarks.size && endIdx < landmarks.size) {
                    val start = FrameMapping.analysisToScreen(
                        landmarks[startIdx].x,
                        landmarks[startIdx].y,
                        extraRotationDegrees,
                        fittedRect
                    )
                    val end = FrameMapping.analysisToScreen(
                        landmarks[endIdx].x,
                        landmarks[endIdx].y,
                        extraRotationDegrees,
                        fittedRect
                    )
                    drawLine(
                        color = Color.White.copy(alpha = if (poseIndex == 0) 0.9f else 0.6f),
                        start = Offset(start.x, start.y),
                        end = Offset(end.x, end.y),
                        strokeWidth = strokeWidth
                    )
                }
            }

            landmarks.forEach { lm ->
                val point = FrameMapping.analysisToScreen(
                    lm.x,
                    lm.y,
                    extraRotationDegrees,
                    fittedRect
                )
                drawCircle(
                    color = jointVisibilityColor(lm.visibility),
                    radius = jointRadius,
                    center = Offset(point.x, point.y)
                )
            }
        }
    }
}

/** Draws a read-only dashed bed ROI outline aligned with the FIT_CENTER PreviewView image rect. */
@Composable
fun BedRoiOverlay(
    bedRoi: BedRoi,
    extraRotationDegrees: Int,
    frameWidth: Int = 480,
    frameHeight: Int = 640,
    modifier: Modifier = Modifier,
    borderColor: Color = Mint
) {
    Canvas(modifier = modifier) {
        val fittedRect = FrameMapping.fittedImageRect(
            viewWidth = size.width,
            viewHeight = size.height,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )
        val screenRect = FrameMapping.bedRoiToScreenRect(
            bedRoi = bedRoi,
            extraRotationDegrees = extraRotationDegrees,
            fittedRect = fittedRect
        )

        drawRect(
            color = borderColor.copy(alpha = 0.08f),
            topLeft = Offset(screenRect.left, screenRect.top),
            size = Size(screenRect.width, screenRect.height)
        )
        drawRect(
            color = borderColor,
            topLeft = Offset(screenRect.left, screenRect.top),
            size = Size(screenRect.width, screenRect.height),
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

fun bedRoiToPreviewRect(bedRoi: BedRoi, extraRotationDegrees: Int): NormalizedRect {
    val p1 = FrameMapping.unrotatePoint(bedRoi.left, bedRoi.top, extraRotationDegrees)
    val p2 = FrameMapping.unrotatePoint(bedRoi.right, bedRoi.bottom, extraRotationDegrees)
    return NormalizedRect(
        left = minOf(p1.x, p2.x).coerceIn(0f, 1f),
        top = minOf(p1.y, p2.y).coerceIn(0f, 1f),
        right = maxOf(p1.x, p2.x).coerceIn(0f, 1f),
        bottom = maxOf(p1.y, p2.y).coerceIn(0f, 1f)
    )
}

fun previewRectToBedRoi(rect: NormalizedRect, extraRotationDegrees: Int): BedRoi {
    val p1 = FrameMapping.rotatePoint(rect.left, rect.top, extraRotationDegrees)
    val p2 = FrameMapping.rotatePoint(rect.right, rect.bottom, extraRotationDegrees)
    return BedRoi(
        left = minOf(p1.x, p2.x).coerceIn(0f, 1f),
        top = minOf(p1.y, p2.y).coerceIn(0f, 1f),
        right = maxOf(p1.x, p2.x).coerceIn(0f, 1f),
        bottom = maxOf(p1.y, p2.y).coerceIn(0f, 1f)
    )
}

private val POSE_CONNECTIONS = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
    11 to 23, 12 to 24, 23 to 24,
    23 to 25, 25 to 27, 24 to 26, 26 to 28,
    27 to 29, 29 to 31, 28 to 30, 30 to 32
)
