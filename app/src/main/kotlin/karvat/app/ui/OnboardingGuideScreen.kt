package karvat.app.ui

import android.view.HapticFeedbackConstants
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import karvat.app.R
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PosturePink
import karvat.app.ui.theme.PostureSky
import karvat.app.ui.theme.PostureViolet
import karvat.app.ui.theme.SurfaceCard
import karvat.app.ui.theme.SurfaceElevated
import karvat.app.ui.theme.TextPrimary
import karvat.app.ui.theme.TextSecondary

/**
 * First-time guide shown before consent (and replayable from Settings -> "How to use Karvat").
 * Step 0: Language picker (English · தமிழ் · हिन्दी).
 * Steps 1..4: Four concise illustrated cards with progress dots, Next, and Skip.
 */
@Composable
fun OnboardingGuideScreen(
    selectedLanguageTag: String,
    onSelectLanguage: (String) -> Unit,
    onComplete: () -> Unit
) {
    val view = LocalView.current
    var stepIndex by remember { mutableIntStateOf(0) } // 0 = language, 1..4 = cards

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(innerPadding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (stepIndex == 0) {
                LanguagePickerContent(
                    selectedLanguageTag = selectedLanguageTag,
                    onSelectLanguage = { tag ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelectLanguage(tag)
                    },
                    onContinue = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        stepIndex = 1
                    },
                    onSkip = onComplete
                )
            } else {
                GuideCardContent(
                    cardNumber = stepIndex,
                    onNext = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        if (stepIndex < 4) {
                            stepIndex += 1
                        } else {
                            onComplete()
                        }
                    },
                    onBack = { stepIndex -= 1 },
                    onSkip = onComplete
                )
            }
        }
    }
}

@Composable
private fun LanguagePickerContent(
    selectedLanguageTag: String,
    onSelectLanguage: (String) -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            color = Mint,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = stringResource(R.string.lang_choose_title),
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = stringResource(R.string.lang_choose_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = TextSecondary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(12.dp))

        val options = listOf(
            "en" to stringResource(R.string.lang_english),
            "ta" to stringResource(R.string.lang_tamil),
            "hi" to stringResource(R.string.lang_hindi)
        )
        options.forEach { (tag, label) ->
            val selected = selectedLanguageTag == tag
            Button(
                onClick = { onSelectLanguage(tag) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selected) Mint else SurfaceElevated,
                    contentColor = if (selected) DarkInk else TextPrimary
                ),
                border = BorderStroke(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) Mint else MaterialTheme.colorScheme.outline
                )
            ) {
                Text(
                    text = if (selected) "✓  $label" else label,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Button(
            onClick = onContinue,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AmberAccent, contentColor = DarkInk)
        ) {
            Text(
                text = stringResource(R.string.action_next),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        TextButton(
            onClick = onSkip,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(
                text = stringResource(R.string.action_skip),
                color = TextSecondary,
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
private fun GuideCardContent(
    cardNumber: Int,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit
) {
    val messageRes = when (cardNumber) {
        1 -> R.string.guide_card_1
        2 -> R.string.guide_card_2
        3 -> R.string.guide_card_3
        else -> R.string.guide_card_4
    }
    val illDesc = stringResource(R.string.cd_guide_illustration, cardNumber)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.guide_step_indicator, cardNumber, 4),
                style = MaterialTheme.typography.labelLarge,
                color = Mint
            )
            TextButton(
                onClick = onSkip,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.action_skip),
                    color = TextSecondary
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .semantics { contentDescription = illDesc },
            shape = RoundedCornerShape(24.dp),
            color = SurfaceCard,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        ) {
            GuideIllustration(step = cardNumber, modifier = Modifier.fillMaxSize().padding(24.dp))
        }

        Text(
            text = stringResource(messageRes),
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        // Progress dots
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (dot in 1..4) {
                val active = dot == cardNumber
                Box(
                    modifier = Modifier
                        .size(width = if (active) 28.dp else 10.dp, height = 10.dp)
                        .clip(CircleShape)
                        .background(if (active) Mint else SurfaceElevated)
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(stringResource(R.string.action_back))
        }
        Button(
            onClick = onNext,
            modifier = Modifier
                .weight(1.4f)
                .heightIn(min = 56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (cardNumber == 4) AmberAccent else Mint,
                contentColor = DarkInk
            )
        ) {
            Text(
                text = if (cardNumber == 4) {
                    stringResource(R.string.guide_start_setup)
                } else {
                    stringResource(R.string.action_next)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** Simple vivid vector-style Canvas illustrations (no bundled photos). */
@Composable
private fun GuideIllustration(step: Int, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f

        when (step) {
            1 -> {
                // Turning clock dial + curved arrow
                drawCircle(color = Mint.copy(alpha = 0.16f), radius = minOf(w, h) * 0.42f, center = Offset(cx, cy))
                drawCircle(
                    color = Mint,
                    radius = minOf(w, h) * 0.34f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 10f)
                )
                drawLine(color = AmberAccent, start = Offset(cx, cy), end = Offset(cx, cy - h * 0.22f), strokeWidth = 10f)
                drawLine(color = TextPrimary, start = Offset(cx, cy), end = Offset(cx + w * 0.16f, cy + h * 0.08f), strokeWidth = 8f)
                drawCircle(color = AmberAccent, radius = 12f, center = Offset(cx, cy))
            }
            2 -> {
                // Bed + phone stand plugged in at foot of bed
                drawRoundRect(
                    color = SurfaceElevated,
                    topLeft = Offset(w * 0.08f, h * 0.56f),
                    size = Size(w * 0.58f, h * 0.26f),
                    cornerRadius = CornerRadius(20f, 20f)
                )
                drawRoundRect(
                    color = PostureSky.copy(alpha = 0.45f),
                    topLeft = Offset(w * 0.12f, h * 0.46f),
                    size = Size(w * 0.16f, h * 0.12f),
                    cornerRadius = CornerRadius(14f, 14f)
                )
                // Phone stand
                drawLine(color = TextSecondary, start = Offset(w * 0.80f, h * 0.84f), end = Offset(w * 0.80f, h * 0.24f), strokeWidth = 10f)
                drawRoundRect(
                    color = Mint,
                    topLeft = Offset(w * 0.72f, h * 0.14f),
                    size = Size(w * 0.14f, h * 0.22f),
                    cornerRadius = CornerRadius(12f, 12f)
                )
                // Charger bolt dot
                drawCircle(color = AmberAccent, radius = 12f, center = Offset(w * 0.80f, h * 0.86f))
            }
            3 -> {
                // Bed outline + three posture badges (Back, Left, Right)
                drawRoundRect(
                    color = Mint.copy(alpha = 0.15f),
                    topLeft = Offset(w * 0.16f, h * 0.18f),
                    size = Size(w * 0.68f, h * 0.64f),
                    cornerRadius = CornerRadius(22f, 22f)
                )
                drawRoundRect(
                    color = Mint,
                    topLeft = Offset(w * 0.16f, h * 0.18f),
                    size = Size(w * 0.68f, h * 0.64f),
                    cornerRadius = CornerRadius(22f, 22f),
                    style = Stroke(width = 7f)
                )
                drawCircle(color = Mint, radius = 22f, center = Offset(w * 0.30f, cy))
                drawCircle(color = PostureViolet, radius = 22f, center = Offset(cx, cy))
                drawCircle(color = PosturePink, radius = 22f, center = Offset(w * 0.70f, cy))
            }
            else -> {
                // Shield + checkmark for on-device privacy & caregiver confirmation
                val shield = Path().apply {
                    moveTo(cx, h * 0.10f)
                    lineTo(cx + w * 0.26f, h * 0.24f)
                    lineTo(cx + w * 0.22f, h * 0.62f)
                    lineTo(cx, h * 0.90f)
                    lineTo(cx - w * 0.22f, h * 0.62f)
                    lineTo(cx - w * 0.26f, h * 0.24f)
                    close()
                }
                drawPath(path = shield, color = Mint.copy(alpha = 0.20f))
                drawPath(path = shield, color = Mint, style = Stroke(width = 9f))
                val check = Path().apply {
                    moveTo(cx - w * 0.11f, cy)
                    lineTo(cx - w * 0.02f, cy + h * 0.12f)
                    lineTo(cx + w * 0.13f, cy - h * 0.10f)
                }
                drawPath(path = check, color = AmberAccent, style = Stroke(width = 12f))
            }
        }
    }
}
