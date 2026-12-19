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
    DETECTED_UNCONFIRMED,
    REJECTED,
    MISSED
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
    val viewLostReason: String? = null
)

/** Discrete audit and notification events emitted by the care engine. */
sealed class CareEvent {
    data class TurnRecorded(
        val evidence: Evidence,
        val from: Posture,
        val to: Posture,
        val at: Long,
        val dueAt: Long,
        val onTime: Boolean
    ) : CareEvent()

    data class ChangeDetected(
        val to: Posture,
        val at: Long,
        val suggestedSide: Posture? = null
    ) : CareEvent()

    data class AlertFired(
        val level: Int,
        val at: Long
    ) : CareEvent()

    data class Snoozed(
        val min: Int,
        val at: Long
    ) : CareEvent()

    data class ViewLost(val at: Long, val reason: String? = null) : CareEvent()

    data class ViewRestored(val at: Long) : CareEvent()

    data class Paused(val at: Long, val reason: String? = null) : CareEvent()

    data class Resumed(val at: Long) : CareEvent()
}
