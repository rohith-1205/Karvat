package karvat.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import karvat.app.data.InputSourceMode
import karvat.app.debug.DebugSettingsButton
import karvat.app.platform.VoiceAvailability
import karvat.app.platform.VoiceLanguage
import karvat.app.pose.LoadedLrModelState
import karvat.app.pose.PostureModelChoice
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.FakeBannerRed
import karvat.app.ui.theme.Mint
import karvat.core.model.CarePlan

/** Bedside settings screen: input source switch, voice language, demo toggle, and setup links. */
@Composable
fun SettingsScreen(
    sourceMode: InputSourceMode,
    plan: CarePlan?,
    voiceLanguage: VoiceLanguage,
    voiceAvailability: VoiceAvailability,
    postureModelChoice: PostureModelChoice,
    loadedModelState: LoadedLrModelState,
    onSelectSource: (InputSourceMode) -> Unit,
    onSelectVoiceLanguage: (VoiceLanguage) -> Unit,
    onSelectPostureModel: (PostureModelChoice) -> Unit,
    onToggleDemoMode: (Boolean) -> Unit,
    onOpenCarePlan: () -> Unit,
    onOpenCalibrate: () -> Unit,
    onOpenPoseDebug: () -> Unit,
    onOpenDataset: () -> Unit = {},
    onBack: () -> Unit
) {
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Posture input source",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onSelectSource(InputSourceMode.CAMERA) },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (sourceMode == InputSourceMode.CAMERA) {
                                    Mint
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                contentColor = if (sourceMode == InputSourceMode.CAMERA) {
                                    DarkInk
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        ) {
                            Text("Camera", fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { onSelectSource(InputSourceMode.FAKE) },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (sourceMode == InputSourceMode.FAKE) {
                                    FakeBannerRed
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                contentColor = MaterialTheme.colorScheme.onBackground
                            )
                        ) {
                            Text("Fake (testing)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Voice prompts",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VoiceLanguage.entries.forEach { lang ->
                            val selected = voiceLanguage == lang
                            val installed = voiceAvailability.isAvailable(lang)
                            Button(
                                onClick = { onSelectVoiceLanguage(lang) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) {
                                        Mint
                                    } else {
                                        MaterialTheme.colorScheme.background
                                    },
                                    contentColor = if (selected) {
                                        DarkInk
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(lang.label, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = when {
                                            !voiceAvailability.initialized -> "..."
                                            installed -> "Ready"
                                            else -> "Missing"
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }

                    if (voiceAvailability.initialized &&
                        voiceLanguage != VoiceLanguage.ENGLISH &&
                        !voiceAvailability.isAvailable(voiceLanguage)
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = AmberAccent.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, AmberAccent)
                        ) {
                            Text(
                                text = "${voiceLanguage.label} voice not installed on this phone — using English",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = AmberAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else if (voiceAvailability.initialized && !voiceAvailability.english) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CoralAlert.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, CoralAlert)
                        ) {
                            Text(
                                text = "No TTS voice engine available on this phone.",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = CoralAlert
                            )
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Posture model",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PostureModelChoice.entries.forEach { choice ->
                            val selected = postureModelChoice == choice
                            val enabled = choice == PostureModelChoice.RULES_V0 || loadedModelState.model != null
                            Button(
                                onClick = { onSelectPostureModel(choice) },
                                enabled = enabled,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) {
                                        Mint
                                    } else {
                                        MaterialTheme.colorScheme.background
                                    },
                                    contentColor = if (selected) {
                                        DarkInk
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            ) {
                                Text(choice.label, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    val lrModel = loadedModelState.model
                    if (lrModel != null) {
                        Text(
                            text = "Model ${lrModel.version} · trained on ${lrModel.trainedOnSubjects} people (${lrModel.trainedOnRows} rows)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (loadedModelState.warningMessage != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = AmberAccent.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, AmberAccent)
                        ) {
                            Text(
                                text = loadedModelState.warningMessage,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = AmberAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (plan != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Demo mode",
                                style = MaterialTheme.typography.titleMedium,
                                color = AmberAccent,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "30-second interval for demonstrations (care plan: ${plan.intervalMin} min).",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = plan.demoMode,
                            onCheckedChange = onToggleDemoMode
                        )
                    }
                }
            }

            Button(
                onClick = onOpenCarePlan,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                Text("Care plan", style = MaterialTheme.typography.titleMedium)
            }

            Button(
                onClick = onOpenCalibrate,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Mint,
                    contentColor = DarkInk
                )
            ) {
                Text("Calibrate camera", style = MaterialTheme.typography.titleMedium)
            }

            OutlinedButton(
                onClick = onOpenPoseDebug,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                Text("Pose debug", style = MaterialTheme.typography.titleMedium)
            }

            DebugSettingsButton(onOpenDataset = onOpenDataset)

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("Back to Monitor", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
