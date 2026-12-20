package karvat.core.report

import karvat.core.care.Evidence
import karvat.core.model.Posture

/** Selectable reporting windows for a downloadable care report. */
enum class ReportPeriodPreset {
    LAST_12_HOURS,
    LAST_24_HOURS,
    LAST_7_DAYS,
    CUSTOM
}

/** Input event snapshot mapped from Room `care_event` rows (pure Kotlin, no Room dependency). */
data class ReportInputEvent(
    val id: Long,
    val patientId: String,
    val type: String,
    val evidence: String?,
    val fromPosture: String?,
    val toPosture: String?,
    val detectedAt: Long,
    val confirmedAt: Long?,
    val dueAt: Long?,
    val onTime: Boolean?,
    val previousDurationMs: Long? = null,
    val caregiverName: String? = null
)

/** Input alert snapshot mapped from Room `alert` rows. */
data class ReportInputAlert(
    val id: Long,
    val patientId: String,
    val dueAt: Long,
    val firedAt: Long,
    val level: Int,
    val ackAt: Long?
)

/** Input per-minute observation summary mapped from Room `observation_minute` rows. */
data class ReportInputMinute(
    val patientId: String,
    val minuteStart: Long,
    val nSupine: Int,
    val nLeft: Int,
    val nRight: Int,
    val nSide: Int,
    val nUnclear: Int,
    val nNone: Int
)

/** Care plan details printed in the report footer/section. */
data class ReportCarePlan(
    val patientAlias: String,
    val intervalMin: Int,
    val graceMin: Int,
    val demoMode: Boolean,
    val rotationOrder: List<Posture> = emptyList()
)

/** Aggregated summary metrics printed in the report's summary cards and posture bar chart. */
data class ReportSummary(
    val turnsTotal: Int,
    val turnsVerified: Int,
    val turnsCaregiverOnly: Int,
    val turnsAutomatic: Int,
    val remindersGiven: Int,
    val remindersMissed: Int,
    val onTimePercent: Int?,
    val averagePositionMs: Long,
    val longestPositionMs: Long,
    val timePerPostureMs: Map<Posture, Long>
)

/** Single row in the report's timeline table and CSV export. */
data class ReportTimelineRow(
    val timeMs: Long,
    val fromPosture: String,
    val toPosture: String,
    val howRecorded: String,
    val confirmedBy: String,
    val responseTimeMs: Long?
)

/** Problem, obstruction, battery/heat, or pause entry recorded during the period. */
data class ReportProblemRow(
    val timeMs: Long,
    val label: String,
    val durationMs: Long?
)

/** Complete pure-Kotlin care report model consumed by PDF and CSV formatters. */
data class CareReportData(
    val patientId: String,
    val displayAlias: String,
    val periodStartMs: Long,
    val periodEndMs: Long,
    val createdAtMs: Long,
    val carePlan: ReportCarePlan,
    val summary: ReportSummary,
    val timelineRows: List<ReportTimelineRow>,
    val problemRows: List<ReportProblemRow>,
    val isEmpty: Boolean,
    val emptyMessage: String?
)

/**
 * Builds a deterministic, patient-isolated [CareReportData] snapshot for a chosen time window.
 *
 * WHY: Keeping aggregation, filtering, filename sanitising, and pagination in pure Kotlin
 * guarantees 100% JVM unit-test coverage with zero Android or network dependencies.
 */
object CareReportBuilder {

    const val EMPTY_PERIOD_MESSAGE = "No data in this period"
    private const val TYPE_TURN_RECORDED = "TURN_RECORDED"
    private const val TYPE_VIEW_LOST = "VIEW_LOST"
    private const val TYPE_VIEW_RESTORED = "VIEW_RESTORED"
    private const val TYPE_PAUSED = "PAUSED"
    private const val TYPE_RESUMED = "RESUMED"

    fun build(
        patientId: String,
        carePlan: ReportCarePlan,
        hidePatientName: Boolean,
        periodStartMs: Long,
        periodEndMs: Long,
        createdAtMs: Long,
        events: List<ReportInputEvent>,
        alerts: List<ReportInputAlert>,
        minutes: List<ReportInputMinute>
    ): CareReportData {
        val scopedEvents = events
            .filter { it.patientId == patientId }
            .filter { (it.confirmedAt ?: it.detectedAt) in periodStartMs..periodEndMs }
            .sortedBy { it.confirmedAt ?: it.detectedAt }

        val scopedAlerts = alerts
            .filter { it.patientId == patientId }
            .filter { it.firedAt in periodStartMs..periodEndMs }
            .sortedBy { it.firedAt }

        val scopedMinutes = minutes
            .filter { it.patientId == patientId }
            .filter { it.minuteStart in periodStartMs..periodEndMs }

        val displayAlias = if (hidePatientName) "Patient" else carePlan.patientAlias.ifBlank { "Patient" }

        val turnEvents = scopedEvents.filter { it.type == TYPE_TURN_RECORDED }
        val completedTurns = turnEvents.filter {
            it.evidence == Evidence.VERIFIED.name ||
                it.evidence == Evidence.CAREGIVER_ONLY.name ||
                it.evidence == Evidence.AUTO_DETECTED.name
        }

        val turnsVerified = completedTurns.count { it.evidence == Evidence.VERIFIED.name }
        val turnsCaregiverOnly = completedTurns.count { it.evidence == Evidence.CAREGIVER_ONLY.name }
        val turnsAutomatic = completedTurns.count { it.evidence == Evidence.AUTO_DETECTED.name }
        val remindersMissed = turnEvents.count { it.evidence == Evidence.MISSED.name }

        // Deduplicate scheduled windows by dueAt so a late turn following MISSED counts as 1 due slot.
        val dueSlots = LinkedHashMap<Long, Boolean>()
        for (ev in turnEvents) {
            val slotKey = ev.dueAt ?: ev.detectedAt
            when (ev.evidence) {
                Evidence.VERIFIED.name,
                Evidence.CAREGIVER_ONLY.name,
                Evidence.AUTO_DETECTED.name -> {
                    val prev = dueSlots[slotKey] ?: false
                    dueSlots[slotKey] = prev || (ev.onTime == true)
                }
                Evidence.MISSED.name -> {
                    dueSlots.putIfAbsent(slotKey, false)
                }
            }
        }
        val onTimePct = if (dueSlots.isNotEmpty()) {
            ((dueSlots.values.count { it } * 100.0) / dueSlots.size).toInt()
        } else {
            null
        }

        val stretches = computePositionStretches(completedTurns)
        val avgStretchMs = if (stretches.isNotEmpty()) stretches.average().toLong() else 0L
        val longestStretchMs = stretches.maxOrNull() ?: 0L

        val timePerPostureMs = computeTimePerPostureMs(scopedMinutes)

        val timelineRows = turnEvents.map { ev ->
            val ts = ev.confirmedAt ?: ev.detectedAt
            val responseMs = if (ev.confirmedAt != null && ev.dueAt != null && ev.confirmedAt >= ev.dueAt) {
                ev.confirmedAt - ev.dueAt
            } else {
                null
            }
            ReportTimelineRow(
                timeMs = ts,
                fromPosture = ev.fromPosture ?: "--",
                toPosture = ev.toPosture ?: "--",
                howRecorded = ev.evidence ?: "--",
                confirmedBy = ev.caregiverName?.takeIf { it.isNotBlank() } ?: "--",
                responseTimeMs = responseMs
            )
        }

        val problemRows = buildProblemRows(scopedEvents)

        val isEmpty = scopedEvents.isEmpty() && scopedAlerts.isEmpty() && scopedMinutes.isEmpty()

        return CareReportData(
            patientId = patientId,
            displayAlias = displayAlias,
            periodStartMs = periodStartMs,
            periodEndMs = periodEndMs,
            createdAtMs = createdAtMs,
            carePlan = carePlan.copy(patientAlias = displayAlias),
            summary = ReportSummary(
                turnsTotal = completedTurns.size,
                turnsVerified = turnsVerified,
                turnsCaregiverOnly = turnsCaregiverOnly,
                turnsAutomatic = turnsAutomatic,
                remindersGiven = scopedAlerts.size,
                remindersMissed = remindersMissed,
                onTimePercent = onTimePct,
                averagePositionMs = avgStretchMs,
                longestPositionMs = longestStretchMs,
                timePerPostureMs = timePerPostureMs
            ),
            timelineRows = timelineRows,
            problemRows = problemRows,
            isEmpty = isEmpty,
            emptyMessage = if (isEmpty) EMPTY_PERIOD_MESSAGE else null
        )
    }

    /** Produces safe file names like `Karvat_Report_Amma_2026-12-20.pdf` with no unsafe chars. */
    fun sanitizeReportFileName(
        alias: String,
        dateIso: String,
        extension: String = "pdf"
    ): String {
        val safeAlias = alias
            .trim()
            .replace(Regex("[^A-Za-z0-9_-]+"), "_")
            .trim('_')
            .take(32)
            .ifBlank { "Patient" }
        val safeDate = dateIso
            .trim()
            .replace(Regex("[^0-9-]+"), "-")
            .trim('-')
            .ifBlank { "report" }
        val safeExt = extension.trim().trimStart('.').lowercase().ifBlank { "pdf" }
        return "Karvat_Report_${safeAlias}_${safeDate}.$safeExt"
    }

    /**
     * Splits timeline rows into deterministic page slices so PDF tables repeat their header
     * cleanly on continuation pages without clipping rows across page breaks.
     */
    fun <T> paginateRows(
        rows: List<T>,
        firstPageCapacity: Int,
        continuationPageCapacity: Int
    ): List<List<T>> {
        require(firstPageCapacity > 0) { "firstPageCapacity must be > 0" }
        require(continuationPageCapacity > 0) { "continuationPageCapacity must be > 0" }
        if (rows.isEmpty()) return emptyList()

        val pages = mutableListOf<List<T>>()
        var index = 0
        val firstEnd = minOf(firstPageCapacity, rows.size)
        pages.add(rows.subList(0, firstEnd))
        index = firstEnd

        while (index < rows.size) {
            val end = minOf(index + continuationPageCapacity, rows.size)
            pages.add(rows.subList(index, end))
            index = end
        }
        return pages
    }

    private fun computePositionStretches(completedTurns: List<ReportInputEvent>): List<Long> {
        val stretches = mutableListOf<Long>()
        for (i in 1 until completedTurns.size) {
            val prevAt = completedTurns[i - 1].confirmedAt ?: completedTurns[i - 1].detectedAt
            val currAt = completedTurns[i].confirmedAt ?: completedTurns[i].detectedAt
            val delta = currAt - prevAt
            if (delta > 0L) stretches.add(delta)
        }
        if (stretches.isEmpty()) {
            completedTurns.mapNotNull { it.previousDurationMs }.filter { it > 0L }.forEach { stretches.add(it) }
        }
        return stretches
    }

    private fun computeTimePerPostureMs(minutes: List<ReportInputMinute>): Map<Posture, Long> {
        val totals = linkedMapOf(
            Posture.SUPINE to 0L,
            Posture.LEFT_SIDE to 0L,
            Posture.RIGHT_SIDE to 0L,
            Posture.SIDE to 0L,
            Posture.UNCLEAR to 0L
        )
        for (min in minutes) {
            val sumSamples = min.nSupine + min.nLeft + min.nRight + min.nSide + min.nUnclear + min.nNone
            if (sumSamples <= 0) continue
            val msPerSample = 60_000.0 / sumSamples
            totals[Posture.SUPINE] = totals.getValue(Posture.SUPINE) + (min.nSupine * msPerSample).toLong()
            totals[Posture.LEFT_SIDE] = totals.getValue(Posture.LEFT_SIDE) + (min.nLeft * msPerSample).toLong()
            totals[Posture.RIGHT_SIDE] = totals.getValue(Posture.RIGHT_SIDE) + (min.nRight * msPerSample).toLong()
            totals[Posture.SIDE] = totals.getValue(Posture.SIDE) + (min.nSide * msPerSample).toLong()
            totals[Posture.UNCLEAR] = totals.getValue(Posture.UNCLEAR) + ((min.nUnclear + min.nNone) * msPerSample).toLong()
        }
        return totals
    }

    private fun buildProblemRows(events: List<ReportInputEvent>): List<ReportProblemRow> {
        val rows = mutableListOf<ReportProblemRow>()
        var openViewLostAt: Long? = null
        var openPausedAt: Long? = null

        for (ev in events) {
            when (ev.type) {
                TYPE_VIEW_LOST -> {
                    openViewLostAt = ev.detectedAt
                    rows.add(
                        ReportProblemRow(
                            timeMs = ev.detectedAt,
                            label = ev.evidence?.takeIf { it.isNotBlank() } ?: "View lost",
                            durationMs = null
                        )
                    )
                }
                TYPE_VIEW_RESTORED -> {
                    val start = openViewLostAt
                    if (start != null && rows.isNotEmpty()) {
                        val lastIdx = rows.indexOfLast { it.timeMs == start }
                        if (lastIdx >= 0) {
                            rows[lastIdx] = rows[lastIdx].copy(durationMs = (ev.detectedAt - start).coerceAtLeast(0L))
                        }
                    }
                    openViewLostAt = null
                }
                TYPE_PAUSED -> {
                    openPausedAt = ev.detectedAt
                    rows.add(
                        ReportProblemRow(
                            timeMs = ev.detectedAt,
                            label = ev.evidence?.takeIf { it.isNotBlank() } ?: "Monitoring paused",
                            durationMs = null
                        )
                    )
                }
                TYPE_RESUMED -> {
                    val start = openPausedAt
                    if (start != null && rows.isNotEmpty()) {
                        val lastIdx = rows.indexOfLast { it.timeMs == start }
                        if (lastIdx >= 0) {
                            rows[lastIdx] = rows[lastIdx].copy(durationMs = (ev.detectedAt - start).coerceAtLeast(0L))
                        }
                    }
                    openPausedAt = null
                }
            }
        }
        return rows
    }
}

/** Pure CSV formatter exporting timeline rows for spreadsheet software. */
object ReportCsvFormatter {
    fun format(report: CareReportData): String = buildString {
        appendLine("time_ms,from_posture,to_posture,how_recorded,confirmed_by,response_time_ms")
        for (row in report.timelineRows) {
            append(row.timeMs)
            append(',')
            append(escape(row.fromPosture))
            append(',')
            append(escape(row.toPosture))
            append(',')
            append(escape(row.howRecorded))
            append(',')
            append(escape(row.confirmedBy))
            append(',')
            append(row.responseTimeMs ?: "")
            appendLine()
        }
    }

    private fun escape(raw: String): String {
        val needsQuotes = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        return if (needsQuotes) "\"${raw.replace("\"", "\"\"")}\"" else raw
    }
}
