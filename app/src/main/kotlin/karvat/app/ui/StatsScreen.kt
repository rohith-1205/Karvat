package karvat.app.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import karvat.app.care.BenchmarkState
import karvat.app.care.MonitorViewModel
import karvat.app.platform.DrainResult
import karvat.app.platform.PerfSnapshot
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.DeepTeal
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PostureGrey
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextOverflow
import karvat.app.ui.theme.SurfaceElevated
import karvat.app.ui.theme.TextPrimary
import karvat.app.ui.theme.TextSecondary
import karvat.core.care.ThermalLevel
import karvat.core.model.Posture
import kotlinx.coroutines.delay
import java.util.Locale

/** Performance, battery, device thermal status, and 10-minute posture breakdown screen. */
@Composable
fun StatsScreen(
    viewModel: MonitorViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val snapshot by viewModel.perfSnapshot.collectAsState()
    val sessionStartedAtMs by viewModel.sessionStartedAtMs.collectAsState()
    val counts by viewModel.last10MinCounts.collectAsState()
    val unclearPct by viewModel.last10MinUnclearPct.collectAsState()
    val benchmarkState by viewModel.benchmarkState.collectAsState()

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        viewModel.refreshStats()
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val durationMs = if (sessionStartedAtMs > 0L) (nowMs - sessionStartedAtMs).coerceAtLeast(0L) else 0L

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
                    text = "Stats",
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Back")
                }
            }

            if (snapshot.thermalBanner != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = CoralAlert.copy(alpha = 0.2f),
                    border = BorderStroke(1.dp, CoralAlert)
                ) {
                    Text(
                        text = snapshot.thermalBanner!!,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.titleMedium,
                        color = CoralAlert,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            InferenceHeroCard(snapshot = snapshot, sessionDurationMs = durationMs)
            BatteryAndThermalCard(snapshot = snapshot)
            Last10MinPostureCard(counts = counts, unclearPct = unclearPct)
            BenchmarkCard(
                state = benchmarkState,
                onStartBenchmark = viewModel::startBenchmark
            )

            Button(
                onClick = { viewModel.exportPerfCsv(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Mint,
                    contentColor = DarkInk
                )
            ) {
                Text(
                    text = "Export performance CSV",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun InferenceHeroCard(
    snapshot: PerfSnapshot,
    sessionDurationMs: Long
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, Mint.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "INFERENCE SPEED",
                style = MaterialTheme.typography.labelLarge,
                color = Mint
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BigStatTile(
                    label = "p50 / p95 ms",
                    value = "${snapshot.p50Ms} / ${snapshot.p95Ms}",
                    accent = Color.White,
                    modifier = Modifier.weight(1.4f)
                )
                BigStatTile(
                    label = "Samples / min",
                    value = "${snapshot.samplesPerMin}",
                    accent = Mint,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BigStatTile(
                    label = "Backend",
                    value = snapshot.backend,
                    accent = AmberAccent,
                    modifier = Modifier.weight(1f)
                )
                BigStatTile(
                    label = "Session duration",
                    value = formatDurationHms(sessionDurationMs),
                    accent = Color.White,
                    modifier = Modifier.weight(1.4f)
                )
            }
        }
    }
}

@Composable
private fun BatteryAndThermalCard(snapshot: PerfSnapshot) {
    val thermalAccent = when (snapshot.thermalLevel) {
        ThermalLevel.SEVERE,
        ThermalLevel.CRITICAL,
        ThermalLevel.EMERGENCY,
        ThermalLevel.SHUTDOWN -> CoralAlert
        ThermalLevel.MODERATE -> AmberAccent
        else -> Mint
    }
    val drainColor = if (snapshot.drainResult is DrainResult.ChargingNotValid) {
        AmberAccent
    } else {
        Color.White
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "BATTERY & THERMAL",
                style = MaterialTheme.typography.labelLarge,
                color = Mint
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BigStatTile(
                    label = "Battery",
                    value = "${snapshot.batteryPct}%",
                    accent = Mint,
                    modifier = Modifier.weight(1f)
                )
                BigStatTile(
                    label = "Charging state",
                    value = if (snapshot.isCharging) "Charging" else "Not charging",
                    accent = if (snapshot.isCharging) AmberAccent else Color.White,
                    modifier = Modifier.weight(1.2f)
                )
            }

            BigStatTile(
                label = "Battery drain",
                value = snapshot.drainResult.displayText(),
                accent = drainColor,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BigStatTile(
                    label = "Battery temperature",
                    value = String.format(Locale.US, "%.1f °C", snapshot.batteryTempC),
                    accent = Color.White,
                    modifier = Modifier.weight(1f)
                )
                BigStatTile(
                    label = "Device thermal status",
                    value = snapshot.thermalLevel.label,
                    accent = thermalAccent,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun Last10MinPostureCard(
    counts: Map<Posture, Int>,
    unclearPct: Float
) {
    val maxCount = (counts.values.maxOrNull() ?: 1).coerceAtLeast(1)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "LAST 10 MIN POSTURES",
                    style = MaterialTheme.typography.labelLarge,
                    color = Mint
                )
                Text(
                    text = String.format(Locale.US, "UNCLEAR: %.1f%%", unclearPct),
                    style = MaterialTheme.typography.labelLarge,
                    color = AmberAccent,
                    fontWeight = FontWeight.Bold
                )
            }

            Posture.entries.forEach { posture ->
                val count = counts[posture] ?: 0
                val fraction = (count.toFloat() / maxCount.toFloat()).coerceIn(0f, 1f)
                // Reuse the canonical postureColor mapping so Stats matches Home and Pose Debug.
                val barColor = postureColor(posture)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = postureDisplayLabel(posture),
                        modifier = Modifier.weight(0.30f),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .weight(0.54f)
                            .height(14.dp)
                            .background(SurfaceElevated, RoundedCornerShape(7.dp))
                    ) {
                        if (count > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction.coerceAtLeast(0.06f))
                                    .height(14.dp)
                                    .background(barColor, RoundedCornerShape(7.dp))
                            )
                        }
                    }
                    Text(
                        text = "$count",
                        modifier = Modifier.weight(0.16f),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = TextPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun BenchmarkCard(
    state: BenchmarkState,
    onStartBenchmark: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "CPU vs GPU BENCHMARK",
                style = MaterialTheme.typography.labelLarge,
                color = Mint
            )
            Text(
                text = "Runs 60 s on CPU then 60 s on GPU using the live camera.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onStartBenchmark,
                enabled = !state.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberAccent,
                    contentColor = DarkInk
                )
            ) {
                Text(
                    text = if (state.isRunning) "Benchmark running..." else "Benchmark CPU vs GPU (2 min)",
                    fontWeight = FontWeight.Bold
                )
            }

            if (state.statusText != null) {
                Text(
                    text = state.statusText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Mint,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (state.gpuUnavailableMessage != null) {
                Text(
                    text = state.gpuUnavailableMessage,
                    style = MaterialTheme.typography.bodyLarge,
                    color = AmberAccent,
                    fontWeight = FontWeight.Bold
                )
            }

            if (state.rows.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = SurfaceElevated
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text("Backend", Modifier.weight(1f), color = Mint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            Text("p50", Modifier.weight(1f), color = Mint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            Text("p95", Modifier.weight(1f), color = Mint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            Text("N", Modifier.weight(0.7f), color = Mint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                        state.rows.forEach { row ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(row.backend, Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text("${row.p50Ms}ms", Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                                Text("${row.p95Ms}ms", Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                                Text("${row.samples}", Modifier.weight(0.7f), color = TextPrimary, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = SurfaceElevated
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary,
                maxLines = 2
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                color = accent,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
