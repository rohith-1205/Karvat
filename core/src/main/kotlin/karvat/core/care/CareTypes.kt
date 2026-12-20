package karvat.core.care

import karvat.core.model.Posture

/** Operating states of the bedside turning care engine. */
enum class CareStateType {
    SETUP,
    CALIBRATING,
    MONITORING,
    DUE,
    CHANGE_DETECTED,
    VIEW_LOST,
    PAUSED
}

/** Provenance / outcome classification of a turn or missed-turn record. */
enum class Evidence {
    VERIFIED,
    CAREGIVER_ONLY,
    AUTO_DETECTED,
    DETECTED_UNCONFIRMED,
    REJECTED,
    MISSED
}

/** Whether a detected turn asks the caregiver before resetting the clock or resets automatically. */
enum class TurnConfirmationMode {
    ASK_CAREGIVER,
    AUTOMATIC
}

/** Live two-stage turn detection status shown in the Home stage chip. */
enum class TurnStage {
    WATCHING,
    TURN_SEEN,
    TURN_COUNTED,
    TURN_CANCELLED
}

/** Immutable snapshot of the care engine exposed over StateFlow. */
data class CareState(
    val type: CareStateType = CareStateType.SETUP,
    val currentPosture: Posture = Posture.UNCLEAR,
    val detectedPosture: Posture? = null,
    val suggestedSide: Posture? = null,
    val lastConfirmedAt: Long = 0L,
    val dueAt: Long = 0L,
    val alertLevel: Int = 0,
    val snoozedUntil: Long? = null,
    val timeInPositionMs: Long = 0L,
    val demoMode: Boolean = false,
    val viewLostReason: String? = null,
    val activeSegmentPosture: Posture = currentPosture,
    val activeSegmentStartedAt: Long = lastConfirmedAt,
    val isAutoTurnPendingConfirm: Boolean = false,
    val turnStage: TurnStage = TurnStage.WATCHING,
    val seenPosture: Posture? = null,
    val turnCancelledPosture: Posture? = null,
    val snoozeCount: Int = 0,
    val snoozeTotalMs: Long = 0L,
    val isSnoozeLimitReached: Boolean = false
) {
    /** True while an active snooze window suppresses alerts and the Level-3 overlay. */
    fun isSnoozedAt(nowMs: Long): Boolean = snoozedUntil != null && nowMs < snoozedUntil

    /** True only when a reminder is actively overdue (DUE with alertLevel >= 1). */
    fun canSnooze(): Boolean = type == CareStateType.DUE && alertLevel >= 1
}

/** Discrete audit and notification events emitted by the care engine. */
sealed class CareEvent {
    data class TurnRecorded(
        val evidence: Evidence,
        val from: Posture,
        val to: Posture,
        val at: Long,
        val dueAt: Long,
        val onTime: Boolean,
        val previousDurationMs: Long? = null
    ) : CareEvent()

    data class ChangeDetected(
        val to: Posture,
        val at: Long,
        val suggestedSide: Posture? = null,
        val from: Posture = Posture.UNCLEAR,
        val previousDurationMs: Long = 0L,
        val autoConfirmed: Boolean = false,
        val dueAt: Long = 0L,
        val onTime: Boolean = false
    ) : CareEvent()

    data class AlertFired(
        val level: Int,
        val at: Long
    ) : CareEvent()

    data class Snoozed(
        val min: Int,
        val at: Long,
        val durationMs: Long = min * CareConfig.MS_PER_MINUTE,
        val untilMs: Long = at + durationMs
    ) : CareEvent()

    data class ViewLost(val at: Long, val reason: String? = null) : CareEvent()

    data class ViewRestored(val at: Long) : CareEvent()

    data class Paused(val at: Long, val reason: String? = null) : CareEvent()

    data class Resumed(val at: Long) : CareEvent()

    /** Stage 1: new posture reached quorum quickly; shown on Home without logging or resetting. */
    data class TurnSeen(val to: Posture, val at: Long) : CareEvent()

    /** Patient returned to the prior posture before Stage 2 hold completed; nothing logged. */
    data class TurnCancelled(val backTo: Posture, val at: Long) : CareEvent()
}
