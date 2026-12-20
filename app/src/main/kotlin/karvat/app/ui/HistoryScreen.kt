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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import karvat.app.data.HistorySummary
import karvat.app.data.HistoryTimelineItem
import karvat.app.data.KarvatRepository
import karvat.app.data.buildHistoryTimeline
import karvat.app.data.computeHistorySummary
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextOverflow
import karvat.app.ui.theme.SurfaceElevated
import karvat.app.ui.theme.TextPrimary
import karvat.app.ui.theme.TextSecondary
import karvat.app.ui.theme.Mint
import karvat.app.ui.theme.PostureGrey
import karvat.app.ui.theme.PostureSky
import karvat.core.care.Evidence
import karvat.core.model.Posture
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Bedside history screen showing daily adherence summary, timeline of turns/alerts, and date selector. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    repository: KarvatRepository,
    patientId: String? = null,
    patientAlias: String? = null,
    onCreateReport: () -> Unit = {},
    onBack: () -> Unit
) {
    val todayStartMs = remember { dayStartMillis(System.currentTimeMillis()) }
    val yesterdayStartMs = remember(todayStartMs) { todayStartMs - ONE_DAY_MS }
    var selectedDayStartMs by remember { mutableLongStateOf(todayStartMs) }
    var showDatePicker by remember { mutableStateOf(false) }

    val rangeEndMs = selectedDayStartMs + ONE_DAY_MS
    val events by remember(repository, patientId, selectedDayStartMs, rangeEndMs) {
        if (patientId != null) {
            repository.observeEventsForPatientInRange(patientId, selectedDayStartMs, rangeEndMs)
        } else {
            repository.observeEventsForRange(selectedDayStartMs, rangeEndMs)
        }
    }.collectAsState(initial = emptyList())
    val alerts by remember(repository, patientId, selectedDayStartMs, rangeEndMs) {
        if (patientId != null) {
            repository.observeAlertsForPatientInRange(patientId, selectedDayStartMs, rangeEndMs)
        } else {
            repository.observeAlertsForRange(selectedDayStartMs, rangeEndMs)
        }
    }.collectAsState(initial = emptyList())

    val nowMs = System.currentTimeMillis()
    val summary = remember(events, nowMs) {
        computeHistorySummary(events = events, nowMs = nowMs)
    }
    val timeline = remember(events, alerts) {
        buildHistoryTimeline(events = events, alerts = alerts)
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (!patientAlias.isNullOrBlank()) "$patientAlias · History" else "Turn history",
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Button(
                        onClick = onCreateReport,
                        modifier = Modifier.padding(end = 8.dp).heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = DarkInk)
                    ) {
                        Text("Create report", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Back")
                    }
                }
            }

            item {
                DaySelectorBar(
                    selectedDayStartMs = selectedDayStartMs,
                    todayStartMs = todayStartMs,
                    yesterdayStartMs = yesterdayStartMs,
                    onSelectDay = { selectedDayStartMs = it },
                    onPickDateClick = { showDatePicker = true }
                )
            }

            item {
                SummaryCard(
                    dayLabel = formatDayTitle(selectedDayStartMs, todayStartMs, yesterdayStartMs),
                    summary = summary
                )
            }

            if (timeline.isEmpty()) {
                item {
                    EmptyHistoryCard()
                }
            } else {
                items(timeline, key = { item ->
                    when (item) {
                        is HistoryTimelineItem.TurnRow -> "turn_${item.id}"
                        is HistoryTimelineItem.AlertRow -> "alert_${item.id}"
                        is HistoryTimelineItem.StatusRow -> "status_${item.id}"
                    }
                }) { item ->
                    when (item) {
                        is HistoryTimelineItem.TurnRow -> TurnTimelineCard(item)
                        is HistoryTimelineItem.AlertRow -> AlertTimelineRow(item)
                        is HistoryTimelineItem.StatusRow -> StatusTimelineRow(item)
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = localDayToUtcMidnight(selectedDayStartMs)
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val utcSelected = datePickerState.selectedDateMillis
                        if (utcSelected != null) {
                            selectedDayStartMs = utcMidnightToLocalDayStart(utcSelected)
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

@Composable
private fun DaySelectorBar(
    selectedDayStartMs: Long,
    todayStartMs: Long,
    yesterdayStartMs: Long,
    onSelectDay: (Long) -> Unit,
    onPickDateClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DayChip(
            label = "Today",
            selected = selectedDayStartMs == todayStartMs,
            onClick = { onSelectDay(todayStartMs) },
            modifier = Modifier.weight(1f)
        )
        DayChip(
            label = "Yesterday",
            selected = selectedDayStartMs == yesterdayStartMs,
            onClick = { onSelectDay(yesterdayStartMs) },
            modifier = Modifier.weight(1f)
        )
        DayChip(
            label = "Pick date",
            selected = selectedDayStartMs != todayStartMs && selectedDayStartMs != yesterdayStartMs,
            onClick = onPickDateClick,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun DayChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Mint else MaterialTheme.colorScheme.surface,
            contentColor = if (selected) DarkInk else MaterialTheme.colorScheme.onSurface
        )
    ) {
        Text(
            text = label,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(
    dayLabel: String,
    summary: HistorySummary
) {
    val adherenceText = summary.adherencePercent?.let { "$it%" } ?: "--"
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
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = dayLabel,
                    modifier = Modifier.padding(end = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = Mint,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Adherence: $adherenceText",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    color = AmberAccent,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricBox(
                    title = "Turns due",
                    value = "${summary.turnsDue}",
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    title = "On time",
                    value = "${summary.turnsOnTime}",
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricBox(
                    title = "Longest position",
                    value = formatDurationHms(summary.longestPositionMs),
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    title = "Unclear periods",
                    value = "${summary.unclearPeriods}",
                    modifier = Modifier.weight(1f)
                )
            }
            if (summary.automaticTurns > 0) {
                Text(
                    text = "Automatic turns: ${summary.automaticTurns}",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = PostureSky,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun MetricBox(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = SurfaceElevated
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun TurnTimelineCard(item: HistoryTimelineItem.TurnRow) {
    val (badgeColor, badgeText) = if (item.isPendingChange) {
        AmberAccent to "Pending"
    } else {
        evidenceStyle(item.evidence)
    }
    val fromLabel = postureLabelFromName(item.fromPosture)
    val toLabel = postureLabelFromName(item.toPosture)
    val durationSuffix = item.previousDurationMs
        ?.takeIf { it > 0L }
        ?.let { " · was on $fromLabel for ${formatShortDuration(it)}" }
        .orEmpty()
    val transitionText = when {
        item.evidence == Evidence.MISSED && !item.isPendingChange -> "Remained $fromLabel"
        item.isPendingChange -> "Turn detected ${formatClockTime(item.timestampMs)} · $fromLabel -> $toLabel$durationSuffix"
        else -> "$fromLabel -> $toLabel$durationSuffix"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, badgeColor.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = formatClockTime(item.timestampMs),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = transitionText,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                if (!item.caregiverName.isNullOrBlank() &&
                    (item.evidence == Evidence.VERIFIED || item.evidence == Evidence.CAREGIVER_ONLY)
                ) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Confirmed by ${item.caregiverName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = badgeColor
            ) {
                Text(
                    text = badgeText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = DarkInk,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AlertTimelineRow(item: HistoryTimelineItem.AlertRow) {
    val ackText = when {
        item.acknowledgedAt != null -> "Ack at ${formatClockTime(item.acknowledgedAt)}"
        item.snoozedUntil != null -> "Snoozed until ${formatClockTime(item.snoozedUntil)}"
        else -> "Not acknowledged"
    }
    val rowColor = if (item.level >= 3) CoralAlert else AmberAccent

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = SurfaceElevated,
        border = BorderStroke(1.dp, rowColor.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${formatClockTime(item.timestampMs)} · Alert Level ${item.level}",
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = rowColor,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = ackText,
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun StatusTimelineRow(item: HistoryTimelineItem.StatusRow) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = SurfaceElevated,
        border = BorderStroke(1.dp, PostureGrey.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.label,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = formatClockTime(item.timestampMs),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun EmptyHistoryCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "No turning events recorded for this day yet",
                style = MaterialTheme.typography.titleMedium,
                color = Mint,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "As monitoring runs, confirmed turns, manual turns, missed turns, and reminders will appear here in chronological order.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun evidenceStyle(evidence: Evidence): Pair<Color, String> = when (evidence) {
    Evidence.VERIFIED -> Mint to "Camera + caregiver"
    Evidence.CAREGIVER_ONLY -> PostureSky to "Caregiver"
    Evidence.AUTO_DETECTED -> PostureSky to "Detected automatically"
    Evidence.DETECTED_UNCONFIRMED -> AmberAccent to "Seen, not confirmed"
    Evidence.REJECTED -> PostureGrey to "Rejected"
    Evidence.MISSED -> CoralAlert to "Missed"
}

private fun formatShortDuration(durationMs: Long): String {
    val totalMinutes = (durationMs.coerceAtLeast(0L)) / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m"
        else -> "${(durationMs.coerceAtLeast(0L)) / 1_000L}s"
    }
}

private fun postureLabelFromName(name: String?): String {
    val posture = Posture.entries.firstOrNull { it.name == name }
    return if (posture != null) postureDisplayLabel(posture) else (name ?: "--")
}

private fun dayStartMillis(timestampMs: Long): Long {
    val cal = Calendar.getInstance().apply {
        timeInMillis = timestampMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

private fun localDayToUtcMidnight(localStartMs: Long): Long {
    val localCal = Calendar.getInstance().apply { timeInMillis = localStartMs }
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(
            localCal.get(Calendar.YEAR),
            localCal.get(Calendar.MONTH),
            localCal.get(Calendar.DAY_OF_MONTH)
        )
    }
    return utcCal.timeInMillis
}

private fun utcMidnightToLocalDayStart(utcMs: Long): Long {
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = utcMs
    }
    val localCal = Calendar.getInstance().apply {
        clear()
        set(
            utcCal.get(Calendar.YEAR),
            utcCal.get(Calendar.MONTH),
            utcCal.get(Calendar.DAY_OF_MONTH),
            0,
            0,
            0
        )
        set(Calendar.MILLISECOND, 0)
    }
    return localCal.timeInMillis
}

private fun formatDayTitle(selectedMs: Long, todayMs: Long, yesterdayMs: Long): String = when (selectedMs) {
    todayMs -> "Today"
    yesterdayMs -> "Yesterday"
    else -> SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault()).format(Date(selectedMs))
}

private const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
