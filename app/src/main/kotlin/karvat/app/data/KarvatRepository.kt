package karvat.app.data

import karvat.core.care.CareEvent
import karvat.core.care.CareState
import karvat.core.care.Evidence
import karvat.core.posture.CameraConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Room-backed persistence repository executing all reads and writes on [Dispatchers.IO].
 * Persists sessions, CareEvents (including MISSED), alerts, and per-minute summaries.
 */
class KarvatRepository(private val db: KarvatDb) {

    @Volatile
    private var pendingChangeRowId: Long? = null
    @Volatile
    private var pendingChangeSessionId: String? = null

    fun observeLatestResetTurn(): Flow<CareEventEntity?> =
        db.careEventDao().observeLatestResetTurn().flowOn(Dispatchers.IO)

    fun observeEventsForRange(startMs: Long, endMs: Long): Flow<List<CareEventEntity>> =
        db.careEventDao().observeInRange(startMs, endMs).flowOn(Dispatchers.IO)

    fun observeAlertsForRange(startMs: Long, endMs: Long): Flow<List<AlertEntity>> =
        db.alertDao().observeInRange(startMs, endMs).flowOn(Dispatchers.IO)

    fun observeObservationMinutesForRange(startMs: Long, endMs: Long): Flow<List<ObservationMinuteEntity>> =
        db.observationMinuteDao().observeInRange(startMs, endMs).flowOn(Dispatchers.IO)

    fun observePerfForSession(sessionId: String): Flow<List<PerfSampleEntity>> =
        db.perfSampleDao().observeForSession(sessionId).flowOn(Dispatchers.IO)

    fun observeRecentPerf(limit: Int = 200): Flow<List<PerfSampleEntity>> =
        db.perfSampleDao().observeRecent(limit).flowOn(Dispatchers.IO)

    suspend fun insertPerfSample(sample: PerfSampleEntity): Long = withContext(Dispatchers.IO) {
        db.perfSampleDao().insert(sample)
    }

    suspend fun getAllPerfSamples(): List<PerfSampleEntity> = withContext(Dispatchers.IO) {
        db.perfSampleDao().getAll()
    }

    suspend fun startSession(
        sessionId: String,
        startedAt: Long,
        cameraConfig: CameraConfig,
        poseBackend: String,
        demoMode: Boolean
    ) = withContext(Dispatchers.IO) {
        db.sessionDao().upsert(
            SessionEntity(
                id = sessionId,
                startedAt = startedAt,
                endedAt = null,
                cameraConfigJson = cameraConfig.toAuditJson(),
                poseBackend = poseBackend,
                demoMode = demoMode
            )
        )
    }

    suspend fun endSession(sessionId: String, endedAt: Long) = withContext(Dispatchers.IO) {
        db.sessionDao().markEnded(sessionId, endedAt)
    }

    suspend fun updateSessionBackend(sessionId: String, backend: String) = withContext(Dispatchers.IO) {
        db.sessionDao().updateBackend(sessionId, backend)
    }

    /** Persists every CareEvent and synchronizes alert acknowledgement / snooze state. */
    suspend fun recordCareEvent(
        sessionId: String,
        event: CareEvent,
        currentState: CareState
    ) = withContext(Dispatchers.IO) {
        when (event) {
            is CareEvent.TurnRecorded -> {
                val isCompletedReset = event.evidence == Evidence.VERIFIED ||
                    event.evidence == Evidence.CAREGIVER_ONLY ||
                    event.evidence == Evidence.AUTO_DETECTED
                val updatesPendingRow = pendingChangeSessionId == sessionId &&
                    pendingChangeRowId != null &&
                    (event.evidence == Evidence.VERIFIED ||
                        event.evidence == Evidence.AUTO_DETECTED ||
                        event.evidence == Evidence.REJECTED ||
                        event.evidence == Evidence.DETECTED_UNCONFIRMED)

                if (updatesPendingRow) {
                    val rowId = pendingChangeRowId!!
                    db.careEventDao().updateTurnOutcome(
                        id = rowId,
                        type = "TURN_RECORDED",
                        evidence = event.evidence.name,
                        toPosture = event.to.name,
                        confirmedAt = if (isCompletedReset) event.at else null,
                        onTime = event.onTime,
                        previousDurationMs = event.previousDurationMs
                    )
                    // Keep the row id when AUTO_DETECTED so a later Yes/No updates the same row.
                    if (event.evidence != Evidence.AUTO_DETECTED) {
                        pendingChangeRowId = null
                        pendingChangeSessionId = null
                    }
                } else {
                    db.careEventDao().insert(
                        CareEventEntity(
                            sessionId = sessionId,
                            type = "TURN_RECORDED",
                            evidence = event.evidence.name,
                            fromPosture = event.from.name,
                            toPosture = event.to.name,
                            detectedAt = event.at,
                            confirmedAt = if (isCompletedReset) event.at else null,
                            dueAt = event.dueAt,
                            onTime = event.onTime,
                            previousDurationMs = event.previousDurationMs
                        )
                    )
                }
                if (isCompletedReset) {
                    db.alertDao().acknowledgeOpenForSession(sessionId, event.at)
                }
            }

            is CareEvent.AlertFired -> {
                db.alertDao().insert(
                    AlertEntity(
                        sessionId = sessionId,
                        dueAt = currentState.dueAt,
                        firedAt = event.at,
                        level = event.level,
                        ackAt = null,
                        snoozedUntil = currentState.snoozedUntil
                    )
                )
            }

            is CareEvent.Snoozed -> {
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        type = "SNOOZED",
                        evidence = null,
                        fromPosture = null,
                        toPosture = null,
                        detectedAt = event.at,
                        confirmedAt = null,
                        dueAt = currentState.dueAt,
                        onTime = null
                    )
                )
                val snoozeUntil = currentState.snoozedUntil
                if (snoozeUntil != null) {
                    db.alertDao().updateSnoozeForOpenAlerts(sessionId, snoozeUntil)
                }
            }

            is CareEvent.ChangeDetected -> {
                val fromName = if (event.from.isValid) event.from.name else currentState.currentPosture.name
                val insertedId = db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        type = "CHANGE_DETECTED",
                        evidence = if (event.autoConfirmed) Evidence.AUTO_DETECTED.name else null,
                        fromPosture = fromName,
                        toPosture = event.to.name,
                        detectedAt = event.at,
                        confirmedAt = if (event.autoConfirmed) event.at else null,
                        dueAt = if (event.dueAt > 0L) event.dueAt else currentState.dueAt,
                        onTime = if (event.autoConfirmed) event.onTime else null,
                        previousDurationMs = event.previousDurationMs
                    )
                )
                pendingChangeRowId = insertedId
                pendingChangeSessionId = sessionId
            }

            is CareEvent.ViewLost -> {
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        type = "VIEW_LOST",
                        evidence = event.reason,
                        fromPosture = null,
                        toPosture = null,
                        detectedAt = event.at,
                        confirmedAt = null,
                        dueAt = currentState.dueAt,
                        onTime = null
                    )
                )
            }

            is CareEvent.ViewRestored -> {
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        type = "VIEW_RESTORED",
                        evidence = null,
                        fromPosture = null,
                        toPosture = null,
                        detectedAt = event.at,
                        confirmedAt = null,
                        dueAt = currentState.dueAt,
                        onTime = null
                    )
                )
            }

            is CareEvent.Paused -> {
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        type = "PAUSED",
                        evidence = event.reason,
                        fromPosture = null,
                        toPosture = null,
                        detectedAt = event.at,
                        confirmedAt = null,
                        dueAt = currentState.dueAt,
                        onTime = null
                    )
                )
            }

            is CareEvent.Resumed -> {
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        type = "RESUMED",
                        evidence = null,
                        fromPosture = null,
                        toPosture = null,
                        detectedAt = event.at,
                        confirmedAt = null,
                        dueAt = currentState.dueAt,
                        onTime = null
                    )
                )
            }
        }
    }

    suspend fun upsertObservationMinute(entity: ObservationMinuteEntity) = withContext(Dispatchers.IO) {
        db.observationMinuteDao().upsert(entity)
    }
}
