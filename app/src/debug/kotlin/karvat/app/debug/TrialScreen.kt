package karvat.app.debug

import android.app.Activity
import android.view.WindowManager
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import karvat.app.care.MonitorViewModel
import karvat.app.data.AppPreferencesStore
import karvat.app.data.InputSourceMode
import karvat.app.platform.DrainResult
import karvat.app.platform.PerfAnalytics
import karvat.app.platform.PerfSamplePoint
import karvat.app.ui.formatDurationHms
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.Mint
import karvat.core.Config
import karvat.core.care.CareEvent
import karvat.core.care.ThermalLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Debug-only field validation logger (V3 turn latency, V4 false prompts, V5 occlusion fail-safe,
 * V8 battery drain) running alongside the live camera and CareEngine.
 */
@Composable
fun TrialLoggerRoute(
    viewModel: MonitorViewModel,
    preferencesStore: AppPreferencesStore,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val careState by viewModel.careState.collectAsState()
    val events by viewModel.events.collectAsState()
    val sourceMode by viewModel.sourceMode.collectAsState()
    val perfSnapshot by viewModel.perfSnapshot.collectAsState()
    val plan by viewModel.plan.collectAsState()

    val trialFile = remember(context) { TrialCsvStore.createSessionFile(context) }
    val loggedRows = remember { mutableStateListOf<TrialRow>() }

    // V3 state
    var v3Count by remember { mutableIntStateOf(0) }
    var v3PendingStartMs by remember { mutableStateOf<Long?>(null) }
    var v3Status by remember { mutableStateOf("Ready") }

    // V4 state
    var v4Count by remember { mutableIntStateOf(0) }
    var v4Running by remember { mutableStateOf(false) }
    var v4StartMs by remember { mutableLongStateOf(0L) }
    var v4Prompts by remember { mutableIntStateOf(0) }

    // V5 state
    var v5Count by remember { mutableIntStateOf(0) }
    var v5Active by remember { mutableStateOf(false) }
    var v5StartMs by remember { mutableLongStateOf(0L) }
    var v5BaselineConfirmedAt by remember { mutableLongStateOf(0L) }
    var v5ViewLostAt by remember { mutableStateOf<Long?>(null) }
    var v5ClockResetEver by remember { mutableStateOf(false) }

    // V8 state
    var v8Running by remember { mutableStateOf(false) }
    var v8Count by remember { mutableIntStateOf(0) }
    var v8StartTempC by remember { mutableStateOf(0f) }
    var v8MaxThermal by remember { mutableStateOf(ThermalLevel.NONE) }
    val v8Samples = remember { mutableStateListOf<PerfSamplePoint>() }
    var v8SummaryText by remember { mutableStateOf<String?>(null) }

    var lastProcessedEventIndex by remember { mutableIntStateOf(events.size) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    DisposableEffect(view) {
        val prev = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }

    // Dim screen cleanly during V8 battery run.
    val activity = context as? Activity
    DisposableEffect(activity, v8Running) {
        val window = activity?.window
        if (window != null) {
            val params = window.attributes
            params.screenBrightness = if (v8Running) {
                0.02f
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = params
        }
        onDispose {
            if (window != null) {
                val params = window.attributes
                params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = params
            }
        }
    }

    fun recordRow(row: TrialRow) {
        TrialCsvStore.appendRow(trialFile, row)
        loggedRows.add(0, row)
    }

    // Observe newly emitted CareEvents for V3/V4/V5.
    LaunchedEffect(events.size) {
        if (events.size < lastProcessedEventIndex) {
            lastProcessedEventIndex = 0
        }
        while (lastProcessedEventIndex < events.size) {
            val event = events[lastProcessedEventIndex]
            lastProcessedEventIndex++

            when (event) {
                is CareEvent.ChangeDetected -> {
                    val v3Start = v3PendingStartMs
                    if (v3Start != null) {
                        val latency = TrialMetrics.computeV3LatencyMs(v3Start, event.at)
                        if (latency != null) {
                            v3PendingStartMs = null
                            v3Status = "Detected in ${latency} ms"
                            recordRow(
                                TrialRow(
                                    trialType = "V3",
                                    trialNo = v3Count,
                                    operatorTime = v3Start,
                                    detectedTime = event.at,
                                    latencyMs = latency,
                                    viewLostFired = null,
                                    clockReset = null,
                                    notes = "detected_${event.to.name}"
                                )
                            )
                        }
                    }

                    if (v4Running) {
                        v4Prompts++
                        recordRow(
                            TrialRow(
                                trialType = "V4",
                                trialNo = v4Count,
                                operatorTime = v4StartMs,
                                detectedTime = event.at,
                                latencyMs = event.at - v4StartMs,
                                viewLostFired = null,
                                clockReset = null,
                                notes = "false_prompt_${event.to.name}"
                            )
                        )
                    }
                }

                is CareEvent.ViewLost -> {
                    if (v5Active && v5ViewLostAt == null) {
                        v5ViewLostAt = event.at
                    }
                }

                else -> Unit
            }
        }
    }

    // Watch clock_reset invariant continuously during V5 occlusion.
    LaunchedEffect(v5Active, careState.lastConfirmedAt) {
        if (v5Active && TrialMetrics.didClockReset(v5BaselineConfirmedAt, careState.lastConfirmedAt)) {
            v5ClockResetEver = true
        }
    }

    // 1 Hz timer loop for V3 timeout, V4 20-min completion, and V8 minute telemetry.
    LaunchedEffect(Unit) {
        var lastV8SampleAt = 0L
        while (true) {
            val current = System.currentTimeMillis()
            nowMs = current

            val v3Start = v3PendingStartMs
            if (v3Start != null && TrialMetrics.isV3TimedOut(v3Start, current, Config.TRIAL_V3_DETECT_TIMEOUT_MS)) {
                v3PendingStartMs = null
                v3Status = "Missed (>60 s)"
                recordRow(
                    TrialRow(
                        trialType = "V3",
                        trialNo = v3Count,
                        operatorTime = v3Start,
                        detectedTime = null,
                        latencyMs = null,
                        viewLostFired = null,
                        clockReset = null,
                        notes = "missed"
                    )
                )
            }

            if (v4Running && current - v4StartMs >= Config.TRIAL_V4_DURATION_MS) {
                v4Running = false
                recordRow(
                    TrialRow(
                        trialType = "V4",
                        trialNo = v4Count,
                        operatorTime = v4StartMs,
                        detectedTime = current,
                        latencyMs = current - v4StartMs,
                        viewLostFired = null,
                        clockReset = null,
                        notes = "still_session_complete prompts=$v4Prompts"
                    )
                )
            }

            if (v8Running && current - lastV8SampleAt >= Config.PERF_SAMPLE_INTERVAL_MS) {
                lastV8SampleAt = current
                viewModel.refreshStats()
                val snap = viewModel.perfSnapshot.value
                v8Samples.add(
                    PerfSamplePoint(
                        tMs = current,
                        batteryPct = snap.batteryPct,
                        isCharging = snap.isCharging,
                        batteryTempC = snap.batteryTempC,
                        thermalLevel = snap.thermalLevel
                    )
                )
                if (snap.thermalLevel.ordinal > v8MaxThermal.ordinal) {
                    v8MaxThermal = snap.thermalLevel
                }
            }
            delay(1_000L)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(innerPadding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Trial logger",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                OutlinedButton(onClick = onBack) {
                    Text("Back")
                }
            }

            if (sourceMode != InputSourceMode.CAMERA) {
                TrialBanner(
                    text = "Warning: Input source is FAKE. Switch to Camera in Settings for real trials.",
                    color = CoralAlert
                )
            }

            if (v5ClockResetEver) {
                TrialBanner(
                    text = "CRITICAL FAIL: lastConfirmedAt changed during occlusion! Clock must NEVER reset.",
                    color = CoralAlert
                )
            }

            // V3 Turn detection
            TrialSectionCard(title = "V3 · Turn detection (Trial $v3Count / ${TrialMetrics.V3_TARGET_COUNT})") {
                Text(
                    text = "Status: $v3Status · Care state: ${careState.type.name}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Button(
                    onClick = {
                        v3Count++
                        v3PendingStartMs = System.currentTimeMillis()
                        v3Status = "Waiting for ChangeDetected (60 s)..."
                    },
                    enabled = v3PendingStartMs == null,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                ) {
                    Text("Turn finished", fontWeight = FontWeight.Bold)
                }
            }

            // V4 False prompts
            TrialSectionCard(title = "V4 · False prompts (Still session)") {
                val elapsed = if (v4Running) formatDurationHms(nowMs - v4StartMs) else "00:00:00"
                Text(
                    text = "Elapsed: $elapsed / 00:20:00 · ChangeDetected count: $v4Prompts",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Button(
                    onClick = {
                        if (!v4Running) {
                            v4Count++
                            v4Prompts = 0
                            v4StartMs = System.currentTimeMillis()
                            v4Running = true
                        } else {
                            v4Running = false
                            val stoppedAt = System.currentTimeMillis()
                            recordRow(
                                TrialRow(
                                    trialType = "V4",
                                    trialNo = v4Count,
                                    operatorTime = v4StartMs,
                                    detectedTime = stoppedAt,
                                    latencyMs = stoppedAt - v4StartMs,
                                    viewLostFired = null,
                                    clockReset = null,
                                    notes = "still_session_stopped prompts=$v4Prompts"
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (v4Running) AmberAccent else Mint,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = if (v4Running) "Stop still session" else "Start still session (20 min)",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // V5 Fail-safe occlusion
            TrialSectionCard(title = "V5 · Occlusion fail-safe (VIEW_LOST)") {
                Text(
                    text = if (v5Active) {
                        "Occluding... VIEW_LOST fired=${v5ViewLostAt != null} · clock_reset=$v5ClockResetEver"
                    } else {
                        "Ready · verifies VIEW_LOST fires and lastConfirmedAt never changes."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (v5ClockResetEver) CoralAlert else MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            v5Count++
                            v5Active = true
                            v5StartMs = System.currentTimeMillis()
                            v5BaselineConfirmedAt = careState.lastConfirmedAt
                            v5ViewLostAt = null
                            v5ClockResetEver = false
                        },
                        enabled = !v5Active,
                        modifier = Modifier.weight(1f).height(50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AmberAccent, contentColor = DarkInk)
                    ) {
                        Text("Occlusion start", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            v5Active = false
                            val endMs = System.currentTimeMillis()
                            val firedAt = v5ViewLostAt
                            val latency = firedAt?.let { it - v5StartMs }
                            recordRow(
                                TrialRow(
                                    trialType = "V5",
                                    trialNo = v5Count,
                                    operatorTime = v5StartMs,
                                    detectedTime = firedAt ?: endMs,
                                    latencyMs = latency,
                                    viewLostFired = firedAt != null,
                                    clockReset = v5ClockResetEver,
                                    notes = if (firedAt != null) "view_lost_ok" else "no_view_lost"
                                )
                            )
                        },
                        enabled = v5Active,
                        modifier = Modifier.weight(1f).height(50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                    ) {
                        Text("Occlusion end", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // V8 Battery run
            TrialSectionCard(title = "V8 · Battery run (Care mode, dimmed)") {
                if (v8Running && perfSnapshot.isCharging) {
                    TrialBanner(text = "Unplug the charger", color = CoralAlert)
                }
                Text(
                    text = "Demo mode: ${plan?.demoMode == true} · Battery: ${perfSnapshot.batteryPct}% · " +
                        "Battery temperature: ${String.format(Locale.US, "%.1f °C", perfSnapshot.batteryTempC)} · " +
                        "Device thermal status: ${perfSnapshot.thermalLevel.label}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (v8SummaryText != null) {
                    Text(
                        text = v8SummaryText!!,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = {
                        if (!v8Running) {
                            v8Count++
                            v8Samples.clear()
                            v8SummaryText = null
                            viewModel.refreshStats()
                            val snap = viewModel.perfSnapshot.value
                            v8StartTempC = snap.batteryTempC
                            v8MaxThermal = snap.thermalLevel
                            v8Samples.add(
                                PerfSamplePoint(
                                    tMs = System.currentTimeMillis(),
                                    batteryPct = snap.batteryPct,
                                    isCharging = snap.isCharging,
                                    batteryTempC = snap.batteryTempC,
                                    thermalLevel = snap.thermalLevel
                                )
                            )
                            scope.launch { preferencesStore.setDemoMode(false) }
                            v8Running = true
                        } else {
                            v8Running = false
                            val endMs = System.currentTimeMillis()
                            viewModel.refreshStats()
                            val snap = viewModel.perfSnapshot.value
                            v8Samples.add(
                                PerfSamplePoint(
                                    tMs = endMs,
                                    batteryPct = snap.batteryPct,
                                    isCharging = snap.isCharging,
                                    batteryTempC = snap.batteryTempC,
                                    thermalLevel = snap.thermalLevel
                                )
                            )
                            if (snap.thermalLevel.ordinal > v8MaxThermal.ordinal) {
                                v8MaxThermal = snap.thermalLevel
                            }
                            val drain = PerfAnalytics.computeBatteryDrain(v8Samples)
                            val drainStr = drain.displayText()
                            val summary = "Drain: $drainStr · Battery temperature: " +
                                "${String.format(Locale.US, "%.1f", v8StartTempC)} -> " +
                                "${String.format(Locale.US, "%.1f °C", snap.batteryTempC)} · " +
                                "Max thermal: ${v8MaxThermal.label}"
                            v8SummaryText = summary
                            val startT = v8Samples.firstOrNull()?.tMs ?: endMs
                            recordRow(
                                TrialRow(
                                    trialType = "V8",
                                    trialNo = v8Count,
                                    operatorTime = startT,
                                    detectedTime = endMs,
                                    latencyMs = endMs - startT,
                                    viewLostFired = null,
                                    clockReset = null,
                                    notes = summary
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (v8Running) CoralAlert else Mint,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = if (v8Running) "Stop battery run" else "Start battery run",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Button(
                onClick = { TrialCsvStore.shareCsv(context, trialFile) },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AmberAccent, contentColor = DarkInk)
            ) {
                Text("Share trials CSV (${loggedRows.size} rows)", fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun TrialBanner(text: String, color: Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = color
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.titleMedium,
            color = DarkInk,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun TrialSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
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
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Mint,
                fontWeight = FontWeight.Bold
            )
            content()
        }
    }
}
