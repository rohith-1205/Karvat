package karvat.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.PrimaryEnd
import karvat.app.ui.theme.PrimaryStart
import karvat.app.ui.theme.StrokeSubtle
import karvat.app.ui.theme.TextPrimary
import karvat.app.ui.theme.TextSecondary
import karvat.core.model.Posture

/** Minimal Canvas silhouette representing a patient lying on their back, left/right side, or unclear. */
@Composable
fun PostureSilhouette(
    posture: Posture,
    tint: Color = postureColor(posture),
    size: Dp = 56.dp,
    modifier: Modifier = Modifier
) {
    val description = when (posture) {
        Posture.SUPINE -> "Lying on back silhouette"
        Posture.LEFT_SIDE -> "Lying on left side silhouette"
        Posture.RIGHT_SIDE -> "Lying on right side silhouette"
        Posture.SIDE -> "Lying on side silhouette"
        Posture.UNCLEAR -> "Unclear posture icon"
        Posture.NO_PERSON -> "No person in bed icon"
    }
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = description }
    ) {
        val w = this.size.width
        val h = this.size.height
        val bedY = h * 0.78f

        // Bed mattress line
        drawLine(
            color = StrokeSubtle,
            start = Offset(w * 0.08f, bedY),
            end = Offset(w * 0.92f, bedY),
            strokeWidth = h * 0.06f,
            cap = StrokeCap.Round
        )

        when (posture) {
            Posture.SUPINE -> {
                // Broad shoulders facing upward, pillow under head
                drawRoundRect(
                    color = tint.copy(alpha = 0.25f),
                    topLeft = Offset(w * 0.14f, h * 0.62f),
                    size = Size(w * 0.20f, h * 0.12f),
                    cornerRadius = CornerRadius(h * 0.05f, h * 0.05f)
                )
                drawCircle(color = tint, radius = h * 0.13f, center = Offset(w * 0.28f, h * 0.50f))
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.40f, h * 0.46f),
                    size = Size(w * 0.46f, h * 0.24f),
                    cornerRadius = CornerRadius(h * 0.10f, h * 0.10f)
                )
            }
            Posture.LEFT_SIDE -> {
                // Figure curled facing left
                drawCircle(color = tint, radius = h * 0.13f, center = Offset(w * 0.30f, h * 0.44f))
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.38f, h * 0.40f),
                    size = Size(w * 0.44f, h * 0.28f),
                    cornerRadius = CornerRadius(h * 0.12f, h * 0.12f)
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.58f, h * 0.56f),
                    end = Offset(w * 0.42f, h * 0.70f),
                    strokeWidth = h * 0.08f,
                    cap = StrokeCap.Round
                )
            }
            Posture.RIGHT_SIDE -> {
                // Figure curled facing right (mirrored)
                drawCircle(color = tint, radius = h * 0.13f, center = Offset(w * 0.70f, h * 0.44f))
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.18f, h * 0.40f),
                    size = Size(w * 0.44f, h * 0.28f),
                    cornerRadius = CornerRadius(h * 0.12f, h * 0.12f)
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.42f, h * 0.56f),
                    end = Offset(w * 0.58f, h * 0.70f),
                    strokeWidth = h * 0.08f,
                    cap = StrokeCap.Round
                )
            }
            Posture.SIDE -> {
                // Neutral side silhouette
                drawCircle(color = tint, radius = h * 0.13f, center = Offset(w * 0.50f, h * 0.34f))
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.38f, h * 0.48f),
                    size = Size(w * 0.24f, h * 0.26f),
                    cornerRadius = CornerRadius(h * 0.10f, h * 0.10f)
                )
            }
            Posture.UNCLEAR -> {
                // Dashed outline silhouette for obscured/unclear view
                drawCircle(
                    color = tint,
                    radius = h * 0.24f,
                    center = Offset(w * 0.50f, h * 0.44f),
                    style = Stroke(width = h * 0.08f)
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.50f, h * 0.33f),
                    end = Offset(w * 0.50f, h * 0.48f),
                    strokeWidth = h * 0.07f,
                    cap = StrokeCap.Round
                )
                drawCircle(color = tint, radius = h * 0.045f, center = Offset(w * 0.50f, h * 0.57f))
            }
            Posture.NO_PERSON -> {
                // Empty bed frame
                drawRoundRect(
                    color = tint.copy(alpha = 0.55f),
                    topLeft = Offset(w * 0.16f, h * 0.56f),
                    size = Size(w * 0.22f, h * 0.14f),
                    cornerRadius = CornerRadius(h * 0.06f, h * 0.06f),
                    style = Stroke(width = h * 0.05f)
                )
                drawLine(
                    color = tint.copy(alpha = 0.4f),
                    start = Offset(w * 0.12f, h * 0.40f),
                    end = Offset(w * 0.12f, bedY),
                    strokeWidth = h * 0.06f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/** Circular gradient countdown ring transitioning smoothly to amber at DUE and coral at alert level 3. */
@Composable
fun CountdownRing(
    progress: Float,
    timeText: String,
    captionText: String,
    isDue: Boolean,
    isLevel3: Boolean,
    modifier: Modifier = Modifier
) {
    val startColor by animateColorAsState(
        targetValue = when {
            isLevel3 -> CoralAlert
            isDue -> AmberAccent
            else -> PrimaryStart
        },
        animationSpec = tween(durationMillis = 250),
        label = "ring_start"
    )
    val endColor by animateColorAsState(
        targetValue = when {
            isLevel3 -> CoralAlert
            isDue -> AmberAccent
            else -> PrimaryEnd
        },
        animationSpec = tween(durationMillis = 250),
        label = "ring_end"
    )
    val clampedProgress = progress.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .size(210.dp)
            .semantics { contentDescription = "$captionText $timeText" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(210.dp)) {
            val strokePx = 14.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = StrokeSubtle.copy(alpha = 0.65f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (clampedProgress > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(startColor, endColor, startColor)),
                    startAngle = -90f,
                    sweepAngle = 360f * clampedProgress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = captionText,
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Bold,
                color = when {
                    isLevel3 -> CoralAlert
                    isDue -> AmberAccent
                    else -> TextPrimary
                },
                maxLines = 1
            )
        }
    }
}
