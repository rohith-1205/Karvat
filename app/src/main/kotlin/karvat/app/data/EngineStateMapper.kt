package karvat.app.data

import karvat.core.care.CareConfig
import karvat.core.care.CareState
import karvat.core.care.CareStateType
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.posture.CameraConfig
import java.util.Locale

/** Essential CareEngine fields persisted across app restarts so dueAt remains unchanged. */
data class PersistedEngineState(
    val type: CareStateType,
    val currentPosture: Posture,
    val lastConfirmedAt: Long,
    val alertLevel: Int,
    val snoozedUntil: Long?,
    val demoMode: Boolean
)

/** Extracts persistable snapshot from [CareState], returning null while in SETUP. */
fun CareState.toPersistedState(): PersistedEngineState? {
    if (type == CareStateType.SETUP || !currentPosture.isValid) {
        return null
    }
    val safeType = when (type) {
        CareStateType.CHANGE_DETECTED -> if (alertLevel > 0) CareStateType.DUE else CareStateType.MONITORING
        else -> type
    }
    return PersistedEngineState(
        type = safeType,
        currentPosture = currentPosture,
        lastConfirmedAt = lastConfirmedAt,
        alertLevel = alertLevel.coerceIn(0, 3),
        snoozedUntil = snoozedUntil,
        demoMode = demoMode
    )
}

/** Rebuilds [CareState] from a persisted snapshot using [plan] so dueAt matches T14. */
fun PersistedEngineState.toRestoredCareState(plan: CarePlan): CareState {
    val intervalMs = if (plan.demoMode) {
        CareConfig.DEMO_INTERVAL
    } else {
        plan.intervalMin * CareConfig.MS_PER_MINUTE
    }
    return CareState(
        type = type,
        currentPosture = currentPosture,
        detectedPosture = null,
        lastConfirmedAt = lastConfirmedAt,
        dueAt = lastConfirmedAt + intervalMs,
        alertLevel = alertLevel.coerceIn(0, 3),
        snoozedUntil = snoozedUntil,
        timeInPositionMs = 0L,
        demoMode = plan.demoMode
    )
}

/** Compact JSON representation of [CameraConfig] for session audit rows. */
fun CameraConfig.toAuditJson(): String = String.format(
    Locale.US,
    "{\"bedQuad\":{\"tl\":[%.4f,%.4f],\"tr\":[%.4f,%.4f],\"br\":[%.4f,%.4f],\"bl\":[%.4f,%.4f]},\"rot\":%d,\"sideSign\":%d,\"lr\":%b}",
    bedQuad.topLeft.x,
    bedQuad.topLeft.y,
    bedQuad.topRight.x,
    bedQuad.topRight.y,
    bedQuad.bottomRight.x,
    bedQuad.bottomRight.y,
    bedQuad.bottomLeft.x,
    bedQuad.bottomLeft.y,
    extraRotationDeg,
    sideSign,
    reportLeftRight
)
