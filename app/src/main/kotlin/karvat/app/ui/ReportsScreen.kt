package karvat.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import karvat.app.R
import karvat.app.data.KarvatRepository
import karvat.app.report.PdfReportGenerator
import karvat.app.report.ReportStorage
import karvat.app.report.SavedReportFile
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.TextSecondary
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.report.CareReportBuilder
import karvat.core.report.ReportCarePlan
import karvat.core.report.ReportCsvFormatter
import karvat.core.report.ReportInputAlert
import karvat.core.report.ReportInputEvent
import karvat.core.report.ReportInputMinute
import karvat.core.report.ReportPeriodPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local offline Care Report generator & library screen.
 * Creates PDF/CSV copies in app storage and exports to user-chosen phone folders via
 * ACTION_CREATE_DOCUMENT (no storage permission, no internet, no automatic sharing).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    repository: KarvatRepository,
    patientId: String,
    carePlan: CarePlan?,
    rotationOrder: List<Posture>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedPreset by remember { mutableStateOf(ReportPeriodPreset.LAST_24_HOURS) }
    var customStartMs by remember { mutableLongStateOf(System.currentTimeMillis() - 24 * 60 * 60_000L) }
    var showStartPicker by remember { mutableStateOf(false) }
    var hidePatientName by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var lastCreatedFile by remember { mutableStateOf<File?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    var savedReports by remember { mutableStateOf(ReportStorage.listReports(context)) }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val src = pendingSaveFile
        pendingSaveFile = null
        if (uri != null && src != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { ReportStorage.copyToUri(context, src, uri) }
                statusMessage = if (ok) {
                    context.getString(R.string.report_saved_to_phone)
                } else {
                    context.getString(R.string.report_save_failed)
                }
            }
        }
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val src = pendingSaveFile
        pendingSaveFile = null
        if (uri != null && src != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { ReportStorage.copyToUri(context, src, uri) }
                statusMessage = if (ok) {
                    context.getString(R.string.report_saved_to_phone)
                } else {
                    context.getString(R.string.report_save_failed)
                }
            }
        }
    }

    fun generateReport(asPdf: Boolean) {
        if (isGenerating) return
        isGenerating = true
        statusMessage = null
        scope.launch {
            val nowMs = System.currentTimeMillis()
            val startMs = when (selectedPreset) {
                ReportPeriodPreset.LAST_12_HOURS -> nowMs - 12 * 60 * 60_000L
                ReportPeriodPreset.LAST_24_HOURS -> nowMs - 24 * 60 * 60_000L
                ReportPeriodPreset.LAST_7_DAYS -> nowMs - 7L * 24 * 60 * 60_000L
                ReportPeriodPreset.CUSTOM -> customStartMs.coerceAtMost(nowMs - 60_000L)
            }
            val activePlan = carePlan ?: CarePlan("Patient", intervalMin = 120, graceMin = 15, demoMode = false)
            val created = withContext(Dispatchers.IO) {
                val evs = repository.observeEventsForPatientInRange(patientId, startMs, nowMs).first()
                    .map { e ->
                        ReportInputEvent(
                            id = e.id,
                            patientId = e.patientId,
                            type = e.type,
                            evidence = e.evidence,
                            fromPosture = e.fromPosture,
                            toPosture = e.toPosture,
                            detectedAt = e.detectedAt,
                            confirmedAt = e.confirmedAt,
                            dueAt = e.dueAt,
                            onTime = e.onTime,
                            previousDurationMs = e.previousDurationMs,
                            caregiverName = e.caregiverName
                        )
                    }
                val als = repository.observeAlertsForPatientInRange(patientId, startMs, nowMs).first()
                    .map { a ->
                        ReportInputAlert(
                            id = a.id,
                            patientId = a.patientId,
                            dueAt = a.dueAt,
                            firedAt = a.firedAt,
                            level = a.level,
                            ackAt = a.ackAt
                        )
                    }
                val mins = repository.observeObservationMinutesForPatientInRange(patientId, startMs, nowMs).first()
                    .map { m ->
                        ReportInputMinute(
                            patientId = m.patientId,
                            minuteStart = m.minuteStart,
                            nSupine = m.nSupine,
                            nLeft = m.nLeft,
                            nRight = m.nRight,
                            nSide = m.nSide,
                            nUnclear = m.nUnclear,
                            nNone = m.nNone
                        )
                    }

                val reportData = CareReportBuilder.build(
                    patientId = patientId,
                    carePlan = ReportCarePlan(
                        patientAlias = activePlan.patientAlias,
                        intervalMin = activePlan.intervalMin,
                        graceMin = activePlan.graceMin,
                        demoMode = activePlan.demoMode,
                        rotationOrder = rotationOrder
                    ),
                    hidePatientName = hidePatientName,
                    periodStartMs = startMs,
                    periodEndMs = nowMs,
                    createdAtMs = nowMs,
                    events = evs,
                    alerts = als,
                    minutes = mins
                )
                val dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
                val fileName = CareReportBuilder.sanitizeReportFileName(
                    alias = reportData.displayAlias,
                    dateIso = dateIso,
                    extension = if (asPdf) "pdf" else "csv"
                )
                val file = if (asPdf) {
                    PdfReportGenerator.generate(context, reportData, fileName)
                } else {
                    ReportStorage.saveCsv(context, fileName, ReportCsvFormatter.format(reportData))
                }
                file to reportData.isEmpty
            }
            val (file, wasEmpty) = created
            lastCreatedFile = file
            savedReports = ReportStorage.listReports(context)
            statusMessage = if (wasEmpty) {
                CareReportBuilder.EMPTY_PERIOD_MESSAGE
            } else {
                context.getString(R.string.report_ready, file.name)
            }
            isGenerating = false
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.reports_title),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_back))
                    }
                }
            }

            item {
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
                            text = stringResource(R.string.reports_create_heading),
                            style = MaterialTheme.typography.titleMedium,
                            color = Mint,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                ReportPeriodPreset.LAST_12_HOURS to stringResource(R.string.report_period_12h),
                                ReportPeriodPreset.LAST_24_HOURS to stringResource(R.string.report_period_24h),
                                ReportPeriodPreset.LAST_7_DAYS to stringResource(R.string.report_period_7d),
                                ReportPeriodPreset.CUSTOM to stringResource(R.string.report_period_custom)
                            ).forEach { (preset, label) ->
                                val selected = selectedPreset == preset
                                Button(
                                    onClick = {
                                        selectedPreset = preset
                                        if (preset == ReportPeriodPreset.CUSTOM) showStartPicker = true
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (selected) Mint else MaterialTheme.colorScheme.background,
                                        contentColor = if (selected) DarkInk else MaterialTheme.colorScheme.onSurface
                                    )
                                ) {
                                    Text(label, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.report_hide_patient_name),
                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Switch(checked = hidePatientName, onCheckedChange = { hidePatientName = it })
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { generateReport(asPdf = true) },
                                enabled = !isGenerating,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AmberAccent, contentColor = DarkInk)
                            ) {
                                Text(stringResource(R.string.report_create_pdf), fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { generateReport(asPdf = false) },
                                enabled = !isGenerating,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                            ) {
                                Text(stringResource(R.string.report_create_csv), fontWeight = FontWeight.Bold)
                            }
                        }

                        if (isGenerating) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = Mint)
                                Text(stringResource(R.string.report_creating), color = TextSecondary)
                            }
                        }
                    }
                }
            }

            val created = lastCreatedFile
            if (created != null && statusMessage != null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = Mint.copy(alpha = 0.14f),
                        border = BorderStroke(1.5.dp, Mint)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(statusMessage!!, color = Mint, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { ReportStorage.openWithViewer(context, created) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                                ) {
                                    Text(stringResource(R.string.action_open), fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        pendingSaveFile = created
                                        if (created.name.endsWith(".pdf")) {
                                            savePdfLauncher.launch(created.name)
                                        } else {
                                            saveCsvLauncher.launch(created.name)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Text(stringResource(R.string.report_save_to_phone))
                                }
                            }
                            OutlinedButton(
                                onClick = { ReportStorage.share(context, created) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                            ) {
                                Text(stringResource(R.string.report_share))
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.reports_saved_heading),
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
            }

            if (savedReports.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.reports_empty_list),
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            } else {
                items(savedReports, key = { it.file.absolutePath }) { item ->
                    SavedReportCard(
                        item = item,
                        onOpen = { ReportStorage.openWithViewer(context, item.file) },
                        onSave = {
                            pendingSaveFile = item.file
                            if (item.name.endsWith(".pdf")) {
                                savePdfLauncher.launch(item.name)
                            } else {
                                saveCsvLauncher.launch(item.name)
                            }
                        },
                        onShare = { ReportStorage.share(context, item.file) },
                        onDelete = {
                            ReportStorage.delete(item.file)
                            savedReports = ReportStorage.listReports(context)
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showStartPicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = customStartMs)
        DatePickerDialog(
            onDismissRequest = { showStartPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { customStartMs = it }
                    showStartPicker = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showStartPicker = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        ) {
            DatePicker(state = state)
        }
    }
}

@Composable
private fun SavedReportCard(
    item: SavedReportFile,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val kb = (item.sizeBytes / 1024L).coerceAtLeast(1L)
    val dateStr = remember(item.modifiedAtMs) {
        SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(item.modifiedAtMs))
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(item.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
            Text("$dateStr · ${kb} KB", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                ) { Text(stringResource(R.string.action_open), maxLines = 1) }
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                ) { Text(stringResource(R.string.action_save), maxLines = 1) }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                ) { Text(stringResource(R.string.report_share), maxLines = 1) }
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text("✕", color = CoralAlert) }
            }
        }
    }
}
