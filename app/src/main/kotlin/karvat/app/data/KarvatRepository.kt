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
    @Volatile
    private var pendingChangePatientId: String? = null

    fun observeLatestResetTurnForPatient(patientId: String): Flow<CareEventEntity?> =
        db.careEventDao().observeLatestResetTurnForPatient(patientId).flowOn(Dispatchers.IO)

    fun observeLatestResetTurn(): Flow<CareEventEntity?> =
        db.careEventDao().observeLatestResetTurn().flowOn(Dispatchers.IO)

    fun observeEventsForPatientInRange(patientId: String, startMs: Long, endMs: Long): Flow<List<CareEventEntity>> =
        db.careEventDao().observeInRangeForPatient(patientId, startMs, endMs).flowOn(Dispatchers.IO)

    fun observeEventsForRange(startMs: Long, endMs: Long): Flow<List<CareEventEntity>> =
        db.careEventDao().observeInRange(startMs, endMs).flowOn(Dispatchers.IO)

    fun observeAlertsForPatientInRange(patientId: String, startMs: Long, endMs: Long): Flow<List<AlertEntity>> =
        db.alertDao().observeInRangeForPatient(patientId, startMs, endMs).flowOn(Dispatchers.IO)

    fun observeAlertsForRange(startMs: Long, endMs: Long): Flow<List<AlertEntity>> =
        db.alertDao().observeInRange(startMs, endMs).flowOn(Dispatchers.IO)

    fun observeObservationMinutesForPatientInRange(
        patientId: String,
        startMs: Long,
        endMs: Long
    ): Flow<List<ObservationMinuteEntity>> =
        db.observationMinuteDao().observeInRangeForPatient(patientId, startMs, endMs).flowOn(Dispatchers.IO)

    fun observeObservationMinutesForRange(startMs: Long, endMs: Long): Flow<List<ObservationMinuteEntity>> =
        db.observationMinuteDao().observeInRange(startMs, endMs).flowOn(Dispatchers.IO)

    fun observePerfForSession(sessionId: String): Flow<List<PerfSampleEntity>> =
        db.perfSampleDao().observeForSession(sessionId).flowOn(Dispatchers.IO)

    fun observeRecentPerfForPatient(patientId: String, limit: Int = 200): Flow<List<PerfSampleEntity>> =
        db.perfSampleDao().observeRecentForPatient(patientId, limit).flowOn(Dispatchers.IO)

    fun observeRecentPerf(limit: Int = 200): Flow<List<PerfSampleEntity>> =
        db.perfSampleDao().observeRecent(limit).flowOn(Dispatchers.IO)

    suspend fun insertPerfSample(sample: PerfSampleEntity): Long = withContext(Dispatchers.IO) {
        db.perfSampleDao().insert(sample)
    }

    suspend fun getAllPerfSamplesForPatient(patientId: String): List<PerfSampleEntity> = withContext(Dispatchers.IO) {
        db.perfSampleDao().getAllForPatient(patientId)
    }

    suspend fun getAllPerfSamples(): List<PerfSampleEntity> = withContext(Dispatchers.IO) {
        db.perfSampleDao().getAll()
    }

    /** Deletes ONLY the specified patient's events, alerts, minute summaries, and perf samples. */
    suspend fun deletePatientData(patientId: String) = withContext(Dispatchers.IO) {
        db.careEventDao().deleteForPatient(patientId)
        db.alertDao().deleteForPatient(patientId)
        db.observationMinuteDao().deleteForPatient(patientId)
        db.perfSampleDao().deleteForPatient(patientId)
        if (pendingChangePatientId == patientId) {
            pendingChangeRowId = null
            pendingChangeSessionId = null
            pendingChangePatientId = null
        }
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
        currentState: CareState,
        patientId: String = LEGACY_PATIENT_ID,
        caregiverName: String? = null
    ) = withContext(Dispatchers.IO) {
        when (event) {
            is CareEvent.TurnRecorded -> {
                val isCompletedReset = event.evidence == Evidence.VERIFIED ||
                    event.evidence == Evidence.CAREGIVER_ONLY ||
                    event.evidence == Evidence.AUTO_DETECTED
                val isHumanConfirmation = event.evidence == Evidence.VERIFIED ||
                    event.evidence == Evidence.CAREGIVER_ONLY
                val attribution = caregiverName?.takeIf { isHumanConfirmation && it.isNotBlank() }
                val updatesPendingRow = pendingChangeSessionId == sessionId &&
                    pendingChangePatientId == patientId &&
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
                        previousDurationMs = event.previousDurationMs,
                        caregiverName = attribution
                    )
                    // Keep the row id when AUTO_DETECTED so a later Yes/No updates the same row.
                    if (event.evidence != Evidence.AUTO_DETECTED) {
                        pendingChangeRowId = null
                        pendingChangeSessionId = null
                        pendingChangePatientId = null
                    }
                } else {
                    db.careEventDao().insert(
                        CareEventEntity(
                            sessionId = sessionId,
                            patientId = patientId,
                            type = "TURN_RECORDED",
                            evidence = event.evidence.name,
                            fromPosture = event.from.name,
                            toPosture = event.to.name,
                            detectedAt = event.at,
                            confirmedAt = if (isCompletedReset) event.at else null,
                            dueAt = event.dueAt,
                            onTime = event.onTime,
                            previousDurationMs = event.previousDurationMs,
                            caregiverName = attribution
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
                        patientId = patientId,
                        dueAt = currentState.dueAt,
                        firedAt = event.at,
                        level = event.level,
                        ackAt = null,
                        snoozedUntil = currentState.snoozedUntil
                    )
                )
            }

            is CareEvent.Snoozed -> {
                val durText = if (event.durationMs < 60_000L) {
                    "${(event.durationMs / 1_000L).coerceAtLeast(1L)} s"
                } else {
                    "${event.min} min"
                }
                val untilFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(event.untilMs))
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        patientId = patientId,
                        type = "SNOOZED",
                        evidence = "Snoozed $durText until $untilFmt",
                        fromPosture = null,
                        toPosture = null,
                        detectedAt = event.at,
                        confirmedAt = null,
                        dueAt = currentState.dueAt,
                        onTime = null,
                        previousDurationMs = event.durationMs
                    )
                )
                db.alertDao().updateSnoozeForOpenAlerts(sessionId, event.untilMs)
            }

            is CareEvent.ChangeDetected -> {
                val fromName = if (event.from.isValid) event.from.name else currentState.currentPosture.name
                val insertedId = db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        patientId = patientId,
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
                pendingChangePatientId = patientId
            }

            is CareEvent.ViewLost -> {
                db.careEventDao().insert(
                    CareEventEntity(
                        sessionId = sessionId,
                        patientId = patientId,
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
                        patientId = patientId,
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
                        patientId = patientId,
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
                        patientId = patientId,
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

            // Stage 1 preview and cancellation never write history rows.
            is CareEvent.TurnSeen,
            is CareEvent.TurnCancelled -> Unit
        }
    }

    suspend fun upsertObservationMinute(entity: ObservationMinuteEntity) = withContext(Dispatchers.IO) {
        db.observationMinuteDao().upsert(entity)
    }
}
