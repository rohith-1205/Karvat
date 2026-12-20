package karvat.app.data

import karvat.core.care.Evidence

/** Aggregated metrics displayed on the History screen's summary card for one day. */
data class HistorySummary(
    val turnsDue: Int,
    val turnsOnTime: Int,
    val adherencePercent: Int?,
    val longestPositionMs: Long,
    val unclearPeriods: Int,
    val automaticTurns: Int = 0
)

/** Unified timeline item rendered newest-first on the History screen. */
sealed class HistoryTimelineItem {
    abstract val timestampMs: Long

    data class TurnRow(
        val id: Long,
        override val timestampMs: Long,
        val evidence: Evidence,
        val fromPosture: String?,
        val toPosture: String?,
        val onTime: Boolean,
        val previousDurationMs: Long? = null,
        val isPendingChange: Boolean = false,
        val caregiverName: String? = null
    ) : HistoryTimelineItem()

    data class AlertRow(
        val id: Long,
        override val timestampMs: Long,
        val level: Int,
        val acknowledgedAt: Long?,
        val snoozedUntil: Long?
    ) : HistoryTimelineItem()

    data class StatusRow(
        val id: Long,
        override val timestampMs: Long,
        val label: String
    ) : HistoryTimelineItem()
}

/** Computes turns due, turns on time, adherence %, longest position duration, and unclear count. */
fun computeHistorySummary(
    events: List<CareEventEntity>,
    nowMs: Long
): HistorySummary {
    val turnEvents = events.filter { it.type == TYPE_TURN_RECORDED }
    val completedTurns = turnEvents
        .filter {
            it.evidence == Evidence.VERIFIED.name ||
                it.evidence == Evidence.CAREGIVER_ONLY.name ||
                it.evidence == Evidence.AUTO_DETECTED.name
        }
        .sortedBy { it.confirmedAt ?: it.detectedAt }
    val automaticTurns = turnEvents.count { it.evidence == Evidence.AUTO_DETECTED.name }

    // Deduplicate scheduled windows by dueAt so a late turn following MISSED counts as 1 due slot.
    val dueSlots = mutableMapOf<Long, Boolean>()
    turnEvents.forEach { event ->
        val slotKey = event.dueAt ?: event.detectedAt
        when (event.evidence) {
            Evidence.VERIFIED.name,
            Evidence.CAREGIVER_ONLY.name,
            Evidence.AUTO_DETECTED.name -> {
                val previous = dueSlots[slotKey] ?: false
                dueSlots[slotKey] = previous || (event.onTime == true)
            }
            Evidence.MISSED.name -> {
                dueSlots.putIfAbsent(slotKey, false)
            }
        }
    }

    val turnsDue = dueSlots.size
    val turnsOnTime = dueSlots.values.count { it }
    val adherencePercent = if (turnsDue > 0) {
        ((turnsOnTime * 100.0) / turnsDue).toInt()
    } else {
        null
    }

    var longestMs = 0L
    for (i in 1 until completedTurns.size) {
        val prevAt = completedTurns[i - 1].confirmedAt ?: completedTurns[i - 1].detectedAt
        val currAt = completedTurns[i].confirmedAt ?: completedTurns[i].detectedAt
        longestMs = maxOf(longestMs, (currAt - prevAt).coerceAtLeast(0L))
    }
    if (completedTurns.isNotEmpty()) {
        val lastAt = completedTurns.last().confirmedAt ?: completedTurns.last().detectedAt
        if (nowMs > lastAt && nowMs - lastAt < MAX_ACTIVE_DAY_SPAN_MS) {
            longestMs = maxOf(longestMs, nowMs - lastAt)
        }
    }

    val unclearPeriods = events.count { it.type == TYPE_VIEW_LOST }

    return HistorySummary(
        turnsDue = turnsDue,
        turnsOnTime = turnsOnTime,
        adherencePercent = adherencePercent,
        longestPositionMs = longestMs,
        unclearPeriods = unclearPeriods,
        automaticTurns = automaticTurns
    )
}

/** Merges turn records, pending turn detections, and alerts into a newest-first timeline. */
fun buildHistoryTimeline(
    events: List<CareEventEntity>,
    alerts: List<AlertEntity>
): List<HistoryTimelineItem> {
    val turnItems = events.mapNotNull { entity ->
        when (entity.type) {
            TYPE_TURN_RECORDED -> {
                val evidence = Evidence.entries.firstOrNull { it.name == entity.evidence }
                    ?: return@mapNotNull null
                HistoryTimelineItem.TurnRow(
                    id = entity.id,
                    timestampMs = entity.confirmedAt ?: entity.detectedAt,
                    evidence = evidence,
                    fromPosture = entity.fromPosture,
                    toPosture = entity.toPosture,
                    onTime = entity.onTime == true,
                    previousDurationMs = entity.previousDurationMs,
                    isPendingChange = false,
                    caregiverName = entity.caregiverName
                )
            }
            TYPE_CHANGE_DETECTED -> {
                val evidence = Evidence.entries.firstOrNull { it.name == entity.evidence }
                    ?: Evidence.DETECTED_UNCONFIRMED
                HistoryTimelineItem.TurnRow(
                    id = entity.id,
                    timestampMs = entity.detectedAt,
                    evidence = evidence,
                    fromPosture = entity.fromPosture,
                    toPosture = entity.toPosture,
                    onTime = entity.onTime == true,
                    previousDurationMs = entity.previousDurationMs,
                    isPendingChange = entity.evidence == null,
                    caregiverName = entity.caregiverName
                )
            }
            else -> null
        }
    }

    val alertItems = alerts.map { alert ->
        HistoryTimelineItem.AlertRow(
            id = alert.id,
            timestampMs = alert.firedAt,
            level = alert.level,
            acknowledgedAt = alert.ackAt,
            snoozedUntil = alert.snoozedUntil
        )
    }

    val statusItems = events.mapNotNull { entity ->
        val showStatus = (entity.type == TYPE_PAUSED || entity.type == TYPE_VIEW_LOST || entity.type == TYPE_SNOOZED) &&
            !entity.evidence.isNullOrBlank()
        if (!showStatus) return@mapNotNull null
        HistoryTimelineItem.StatusRow(
            id = entity.id,
            timestampMs = entity.detectedAt,
            label = entity.evidence
        )
    }

    return (turnItems + alertItems + statusItems).sortedByDescending { it.timestampMs }
}

private const val TYPE_TURN_RECORDED = "TURN_RECORDED"
private const val TYPE_CHANGE_DETECTED = "CHANGE_DETECTED"
private const val TYPE_VIEW_LOST = "VIEW_LOST"
private const val TYPE_PAUSED = "PAUSED"
private const val TYPE_SNOOZED = "SNOOZED"
private const val MAX_ACTIVE_DAY_SPAN_MS = 24 * 60 * 60 * 1000L
