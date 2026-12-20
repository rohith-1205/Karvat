package karvat.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import karvat.app.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import karvat.app.BuildConfig
import karvat.app.data.InputSourceMode
import karvat.app.data.PatientProfile
import karvat.app.debug.DebugSettingsButton
import karvat.app.debug.DebugTrialsButton
import karvat.app.debug.IS_DEBUG_BUILD
import karvat.app.platform.VoiceAvailability
import karvat.app.platform.VoiceLanguage
import karvat.app.pose.LoadedLrModelState
import karvat.app.pose.PostureModelChoice
import karvat.app.pose.SelectedModel
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.FakeBannerRed
import karvat.app.ui.theme.Mint
import karvat.core.care.TurnConfirmationMode
import karvat.core.model.CarePlan

/** Bedside settings screen: input source, offline voice, model policy card, stats, and setup links. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    sourceMode: InputSourceMode,
    plan: CarePlan?,
    voiceLanguage: VoiceLanguage,
    voiceAvailability: VoiceAvailability,
    selectedModel: SelectedModel,
    loadedModelState: LoadedLrModelState,
    forceLrInDebug: Boolean,
    requestedBackend: String = "CPU",
    activeBackend: String = "CPU",
    preferGpu: Boolean = false,
    gpuError: String? = null,
    gpuBlocked: Boolean = false,
    turnConfirmationMode: TurnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER,
    onSelectTurnConfirmationMode: (TurnConfirmationMode) -> Unit = {},
    muteNonCriticalProblemVoice: Boolean = false,
    onToggleMuteNonCriticalProblemVoice: (Boolean) -> Unit = {},
    appLanguageTag: String = "en",
    onSelectAppLanguage: (String) -> Unit = {},
    onOpenGuide: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onOpenReports: () -> Unit = {},
    profiles: List<PatientProfile> = emptyList(),
    activePatientId: String? = null,
    onSwitchPatient: () -> Unit = {},
    onDeletePatientData: (String) -> Unit = {},
    onSelectSource: (InputSourceMode) -> Unit,
    onSelectVoiceLanguage: (VoiceLanguage) -> Unit,
    onTestVoice: () -> Unit,
    onSelectPostureModel: (PostureModelChoice) -> Unit,
    onToggleForceLrDebug: (Boolean) -> Unit,
    onToggleGpu: (Boolean) -> Unit = {},
    onToggleDemoMode: (Boolean) -> Unit,
    onOpenStats: () -> Unit,
    onOpenCarePlan: () -> Unit,
    onOpenCalibrate: () -> Unit,
    onOpenPoseDebug: () -> Unit,
    onOpenDataset: () -> Unit = {},
    onOpenTrials: () -> Unit = {},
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
            var showDeletePicker by remember { mutableStateOf(false) }
            var pendingDeleteProfile by remember { mutableStateOf<PatientProfile?>(null) }
            var confirmDeleteFinal by remember { mutableStateOf(false) }

            Text(
                text = stringResource(R.string.action_settings),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )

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
                        text = stringResource(R.string.settings_language_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "en" to stringResource(R.string.lang_english),
                            "ta" to stringResource(R.string.lang_tamil),
                            "hi" to stringResource(R.string.lang_hindi)
                        ).forEach { (tag, label) ->
                            val selected = appLanguageTag == tag
                            Button(
                                onClick = { onSelectAppLanguage(tag) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) Mint else MaterialTheme.colorScheme.background,
                                    contentColor = if (selected) DarkInk else MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Text(label, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenGuide,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_how_to_use),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenHelp,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.action_help), maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenReports,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.reports_title), fontWeight = FontWeight.Bold)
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
                        text = "Patient",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Active: ${plan?.patientAlias ?: profiles.firstOrNull { it.id == activePatientId }?.alias ?: "--"}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenCarePlan,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("Edit details", maxLines = 1)
                        }
                        Button(
                            onClick = onSwitchPatient,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                        ) {
                            Text("Switch patient", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = { showDeletePicker = true },
                        enabled = profiles.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.7f))
                    ) {
                        Text("Delete a patient's data", color = CoralAlert, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (showDeletePicker) {
                AlertDialog(
                    onDismissRequest = { showDeletePicker = false },
                    title = { Text("Choose patient to delete") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            profiles.forEach { profile ->
                                OutlinedButton(
                                    onClick = {
                                        showDeletePicker = false
                                        pendingDeleteProfile = profile
                                        confirmDeleteFinal = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(profile.alias)
                                }
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { showDeletePicker = false }) { Text("Cancel") }
                    }
                )
            }

            val deleteTarget = pendingDeleteProfile
            if (deleteTarget != null && !confirmDeleteFinal) {
                AlertDialog(
                    onDismissRequest = { pendingDeleteProfile = null },
                    title = { Text("Delete ${deleteTarget.alias}'s data?") },
                    text = {
                        Text("This will permanently remove all history, alerts, and stats for ${deleteTarget.alias} only. Other patients are untouched.")
                    },
                    confirmButton = {
                        Button(
                            onClick = { confirmDeleteFinal = true },
                            colors = ButtonDefaults.buttonColors(containerColor = CoralAlert, contentColor = DarkInk)
                        ) { Text("Continue") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDeleteProfile = null }) { Text("Cancel") }
                    }
                )
            }
            if (deleteTarget != null && confirmDeleteFinal) {
                AlertDialog(
                    onDismissRequest = {
                        pendingDeleteProfile = null
                        confirmDeleteFinal = false
                    },
                    title = { Text("Confirm permanent deletion") },
                    text = { Text("Tap Delete forever to erase ${deleteTarget.alias} and all of their records from this phone.") },
                    confirmButton = {
                        Button(
                            onClick = {
                                onDeletePatientData(deleteTarget.id)
                                pendingDeleteProfile = null
                                confirmDeleteFinal = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CoralAlert, contentColor = DarkInk)
                        ) { Text("Delete forever", fontWeight = FontWeight.Bold) }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            pendingDeleteProfile = null
                            confirmDeleteFinal = false
                        }) { Text("Cancel") }
                    }
                )
            }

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
                    val showFakeOption = InputSourcePolicy.showFakeInputOption(BuildConfig.DEBUG)
                    val safeSourceMode = InputSourcePolicy.effectiveSourceMode(sourceMode, BuildConfig.DEBUG)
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
                                containerColor = if (safeSourceMode == InputSourceMode.CAMERA) {
                                    Mint
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                contentColor = if (safeSourceMode == InputSourceMode.CAMERA) {
                                    DarkInk
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        ) {
                            Text("Camera", fontWeight = FontWeight.Bold)
                        }
                        if (showFakeOption) {
                            Button(
                                onClick = { onSelectSource(InputSourceMode.FAKE) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (safeSourceMode == InputSourceMode.FAKE) {
                                        FakeBannerRed
                                    } else {
                                        MaterialTheme.colorScheme.background
                                    },
                                    contentColor = MaterialTheme.colorScheme.onBackground
                                )
                            ) {
                                Text("Fake input", fontWeight = FontWeight.Bold)
                            }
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
                        text = "Turn confirmation",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onSelectTurnConfirmationMode(TurnConfirmationMode.ASK_CAREGIVER) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (turnConfirmationMode == TurnConfirmationMode.ASK_CAREGIVER) {
                                    Mint
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                contentColor = if (turnConfirmationMode == TurnConfirmationMode.ASK_CAREGIVER) {
                                    DarkInk
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        ) {
                            Text("Ask caregiver", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        Button(
                            onClick = { onSelectTurnConfirmationMode(TurnConfirmationMode.AUTOMATIC) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (turnConfirmationMode == TurnConfirmationMode.AUTOMATIC) {
                                    AmberAccent
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                contentColor = if (turnConfirmationMode == TurnConfirmationMode.AUTOMATIC) {
                                    DarkInk
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        ) {
                            Text("Automatic", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    Text(
                        text = "Automatic mode can miss a reminder if a turn is detected wrongly.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (turnConfirmationMode == TurnConfirmationMode.AUTOMATIC) {
                            AmberAccent
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (turnConfirmationMode == TurnConfirmationMode.AUTOMATIC) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        }
                    )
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Offline voice prompts",
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                            style = MaterialTheme.typography.titleMedium,
                            color = Mint,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedButton(
                            onClick = onTestVoice,
                            enabled = voiceAvailability.anyOfflineAvailable,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Test voice", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VoiceLanguage.entries.forEach { lang ->
                            val selected = voiceLanguage == lang
                            val installed = voiceAvailability.isAvailable(lang)
                            Button(
                                onClick = { onSelectVoiceLanguage(lang) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 60.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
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
                                    Text(
                                        text = lang.label,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = when {
                                            !voiceAvailability.initialized -> "..."
                                            installed -> "Offline"
                                            else -> "Missing"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    val voiceBanner = voiceAvailability.statusBanner(voiceLanguage)
                    if (voiceBanner != null) {
                        val isFatal = voiceBanner == "Voice unavailable on this phone"
                        val bannerColor = if (isFatal) CoralAlert else AmberAccent
                        val ttsContext = LocalContext.current
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = bannerColor.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, bannerColor)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = voiceBanner,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = bannerColor,
                                    fontWeight = FontWeight.SemiBold
                                )
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            ttsContext.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                                        } catch (_: Throwable) {
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text(stringResource(R.string.action_open_tts_settings))
                                }
                            }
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
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Posture model",
                            style = MaterialTheme.typography.titleMedium,
                            color = Mint,
                            fontWeight = FontWeight.Bold
                        )
                        if (selectedModel.isExperimental) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = AmberAccent
                            ) {
                                Text(
                                    text = "Experimental — not validated",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = DarkInk,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PostureModelChoice.entries.forEach { choice ->
                            val selected = selectedModel.choice == choice
                            val enabled = choice == PostureModelChoice.RULES_V0 ||
                                selectedModel.allowLrByPolicy ||
                                (IS_DEBUG_BUILD && forceLrInDebug && loadedModelState.model != null)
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

                    Text(
                        text = "Active: ${selectedModel.choice.label} · Left/Right: ${if (selectedModel.reportLeftRight) "on" else "off"}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = "Reason: ${selectedModel.reason}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (selectedModel.allowLrByPolicy) Mint else AmberAccent
                    )

                    val meta = selectedModel.meta
                    if (meta != null && meta.nSubjects > 0) {
                        Text(
                            text = "${meta.modelVersion.ifBlank { "lr_v1" }} · trained on ${meta.nSubjects} people · subject-held-out",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (IS_DEBUG_BUILD && loadedModelState.model != null && !selectedModel.allowLrByPolicy) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Force LR v1 (debug only)",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = AmberAccent,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Bypasses ModelPolicy for field testing.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = forceLrInDebug,
                                onCheckedChange = onToggleForceLrDebug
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
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Pose inference backend",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Use GPU delegate",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Requested: $requestedBackend · Active: $activeBackend",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferGpu && !gpuBlocked,
                            enabled = !gpuBlocked,
                            onCheckedChange = onToggleGpu
                        )
                    }
                    if (gpuError != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = AmberAccent.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, AmberAccent)
                        ) {
                            Text(
                                text = gpuError,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = AmberAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            val context = LocalContext.current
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
                        text = "Keep Karvat running",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "For iQOO / vivo phones, allow unrestricted background power use and auto-start so turning reminders continue when the screen locks.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                context.startActivity(intent)
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("Battery settings", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("App details", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Mute non-critical problem voice",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Camera blocked and phone moved alerts always stay audible.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = muteNonCriticalProblemVoice,
                        onCheckedChange = onToggleMuteNonCriticalProblemVoice
                    )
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
                onClick = onOpenStats,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Mint,
                    contentColor = DarkInk
                )
            ) {
                Text("Stats & Benchmark", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
            DebugTrialsButton(onOpenTrials = onOpenTrials)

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
