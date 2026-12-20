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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import karvat.core.posture.BedQuad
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

/**
 * Draws detected MediaPipe pose skeletons aligned with the FIT_CENTER PreviewView image rect.
 * The tracked patient skeleton ([pickedPoseIndex]) is bold in [patientPosture]'s color;
 * all other detected people are thin grey with a "Not tracked" label.
 */
@Composable
fun PoseSkeletonOverlay(
    poses: List<List<Landmark>>,
    extraRotationDegrees: Int,
    frameWidth: Int = 480,
    frameHeight: Int = 640,
    pickedPoseIndex: Int? = null,
    patientPosture: Posture = Posture.NO_PERSON,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val notTrackedLabelStyle = remember {
        TextStyle(
            color = Color(0xFFE2E8F0),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }

    Canvas(modifier = modifier) {
        val fittedRect = FrameMapping.fittedImageRect(
            viewWidth = size.width,
            viewHeight = size.height,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )
        // Draw non-tracked poses first so the patient skeleton always sits cleanly on top.
        val drawOrder = poses.indices.sortedBy { if (it == pickedPoseIndex) 1 else 0 }
        for (poseIndex in drawOrder) {
            val landmarks = poses[poseIndex]
            val isPatient = pickedPoseIndex != null && poseIndex == pickedPoseIndex
            val strokeWidth = if (isPatient) 9f else 3f
            val jointRadius = if (isPatient) 10f else 5f
            val lineColor = if (isPatient) {
                postureColor(patientPosture).copy(alpha = 0.95f)
            } else {
                PostureGrey.copy(alpha = 0.65f)
            }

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
                        color = lineColor,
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
                    color = if (isPatient) jointVisibilityColor(lm.visibility) else PostureGrey.copy(alpha = 0.65f),
                    radius = jointRadius,
                    center = Offset(point.x, point.y)
                )
            }

            if (!isPatient && landmarks.isNotEmpty()) {
                val anchorLm = landmarks.getOrNull(0) ?: landmarks.first()
                val anchor = FrameMapping.analysisToScreen(
                    anchorLm.x,
                    anchorLm.y,
                    extraRotationDegrees,
                    fittedRect
                )
                val measured = textMeasurer.measure("Not tracked", style = notTrackedLabelStyle)
                val pillW = measured.size.width + 16f
                val pillH = measured.size.height + 8f
                val topLeftX = (anchor.x - pillW / 2f).coerceIn(0f, (size.width - pillW).coerceAtLeast(0f))
                val topLeftY = (anchor.y - pillH - 12f).coerceIn(0f, (size.height - pillH).coerceAtLeast(0f))
                drawRect(
                    color = Color(0xCC0F172A),
                    topLeft = Offset(topLeftX, topLeftY),
                    size = Size(pillW, pillH)
                )
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(topLeftX + 8f, topLeftY + 4f)
                )
            }
        }
    }
}

/** Draws a read-only translucent polygon with a dashed outline for the calibrated [BedQuad]. */
@Composable
fun BedQuadOverlay(
    bedQuad: BedQuad,
    extraRotationDegrees: Int,
    frameWidth: Int = 480,
    frameHeight: Int = 640,
    modifier: Modifier = Modifier,
    borderColor: Color = Mint,
    showCornerLabels: Boolean = false
) {
    val textMeasurer = rememberTextMeasurer()
    val cornerLabelStyle = remember {
        TextStyle(
            color = Color(0xFFE2E8F0),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }

    Canvas(modifier = modifier) {
        val fittedRect = FrameMapping.fittedImageRect(
            viewWidth = size.width,
            viewHeight = size.height,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )
        val screenQuad = FrameMapping.bedQuadToScreenQuad(
            bedQuad = bedQuad,
            extraRotationDegrees = extraRotationDegrees,
            fittedRect = fittedRect
        )
        val path = Path().apply {
            moveTo(screenQuad.topLeft.x, screenQuad.topLeft.y)
            lineTo(screenQuad.topRight.x, screenQuad.topRight.y)
            lineTo(screenQuad.bottomRight.x, screenQuad.bottomRight.y)
            lineTo(screenQuad.bottomLeft.x, screenQuad.bottomLeft.y)
            close()
        }

        drawPath(path = path, color = borderColor.copy(alpha = 0.10f))
        drawPath(
            path = path,
            color = borderColor,
            style = Stroke(
                width = 4f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
            )
        )

        if (showCornerLabels) {
            val labels = listOf("TL", "TR", "BR", "BL")
            screenQuad.corners.forEachIndexed { idx, corner ->
                val measured = textMeasurer.measure(labels[idx], style = cornerLabelStyle)
                val x = (corner.x - measured.size.width / 2f).coerceIn(0f, (size.width - measured.size.width).coerceAtLeast(0f))
                val y = (corner.y - measured.size.height - 6f).coerceIn(0f, (size.height - measured.size.height).coerceAtLeast(0f))
                drawText(textLayoutResult = measured, topLeft = Offset(x, y))
            }
        }
    }
}

/** Legacy convenience wrapper drawing a rectangular [BedRoi] as a [BedQuad]. */
@Composable
fun BedRoiOverlay(
    bedRoi: BedRoi,
    extraRotationDegrees: Int,
    frameWidth: Int = 480,
    frameHeight: Int = 640,
    modifier: Modifier = Modifier,
    borderColor: Color = Mint
) {
    BedQuadOverlay(
        bedQuad = BedQuad.fromRect(bedRoi),
        extraRotationDegrees = extraRotationDegrees,
        frameWidth = frameWidth,
        frameHeight = frameHeight,
        modifier = modifier,
        borderColor = borderColor
    )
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
