package karvat.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: SessionEntity)

    @Query("UPDATE session SET endedAt = :endedAt WHERE id = :sessionId")
    suspend fun markEnded(sessionId: String, endedAt: Long)

    @Query("UPDATE session SET poseBackend = :backend WHERE id = :sessionId")
    suspend fun updateBackend(sessionId: String, backend: String)
}

@Dao
interface CareEventDao {
    @Insert
    suspend fun insert(event: CareEventEntity): Long

    @Query(
        "UPDATE care_event SET type = :type, evidence = :evidence, toPosture = :toPosture, " +
            "confirmedAt = :confirmedAt, onTime = :onTime, " +
            "previousDurationMs = COALESCE(:previousDurationMs, previousDurationMs), " +
            "caregiverName = COALESCE(:caregiverName, caregiverName) " +
            "WHERE id = :id"
    )
    suspend fun updateTurnOutcome(
        id: Long,
        type: String,
        evidence: String,
        toPosture: String,
        confirmedAt: Long?,
        onTime: Boolean,
        previousDurationMs: Long?,
        caregiverName: String? = null
    )

    @Query(
        "SELECT * FROM care_event " +
            "WHERE patientId = :patientId AND detectedAt >= :startMs AND detectedAt < :endMs " +
            "ORDER BY detectedAt DESC, id DESC"
    )
    fun observeInRangeForPatient(patientId: String, startMs: Long, endMs: Long): Flow<List<CareEventEntity>>

    @Query(
        "SELECT * FROM care_event " +
            "WHERE detectedAt >= :startMs AND detectedAt < :endMs " +
            "ORDER BY detectedAt DESC, id DESC"
    )
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<CareEventEntity>>

    @Query(
        "SELECT * FROM care_event " +
            "WHERE patientId = :patientId AND type = 'TURN_RECORDED' " +
            "AND evidence IN ('VERIFIED', 'CAREGIVER_ONLY', 'AUTO_DETECTED') " +
            "ORDER BY COALESCE(confirmedAt, detectedAt) DESC, id DESC LIMIT 1"
    )
    fun observeLatestResetTurnForPatient(patientId: String): Flow<CareEventEntity?>

    @Query(
        "SELECT * FROM care_event " +
            "WHERE type = 'TURN_RECORDED' AND evidence IN ('VERIFIED', 'CAREGIVER_ONLY', 'AUTO_DETECTED') " +
            "ORDER BY COALESCE(confirmedAt, detectedAt) DESC, id DESC LIMIT 1"
    )
    fun observeLatestResetTurn(): Flow<CareEventEntity?>

    @Query("DELETE FROM care_event WHERE patientId = :patientId")
    suspend fun deleteForPatient(patientId: String)
}

@Dao
interface AlertDao {
    @Insert
    suspend fun insert(alert: AlertEntity): Long

    @Query(
        "UPDATE alert SET ackAt = :ackAt " +
            "WHERE sessionId = :sessionId AND ackAt IS NULL"
    )
    suspend fun acknowledgeOpenForSession(sessionId: String, ackAt: Long)

    @Query(
        "UPDATE alert SET snoozedUntil = :snoozedUntil " +
            "WHERE sessionId = :sessionId AND ackAt IS NULL"
    )
    suspend fun updateSnoozeForOpenAlerts(sessionId: String, snoozedUntil: Long)

    @Query(
        "SELECT * FROM alert " +
            "WHERE patientId = :patientId AND firedAt >= :startMs AND firedAt < :endMs " +
            "ORDER BY firedAt DESC, id DESC"
    )
    fun observeInRangeForPatient(patientId: String, startMs: Long, endMs: Long): Flow<List<AlertEntity>>

    @Query(
        "SELECT * FROM alert " +
            "WHERE firedAt >= :startMs AND firedAt < :endMs " +
            "ORDER BY firedAt DESC, id DESC"
    )
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<AlertEntity>>

    @Query("DELETE FROM alert WHERE patientId = :patientId")
    suspend fun deleteForPatient(patientId: String)
}

@Dao
interface ObservationMinuteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(minute: ObservationMinuteEntity)

    @Query(
        "SELECT * FROM observation_minute " +
            "WHERE patientId = :patientId AND minuteStart >= :startMs AND minuteStart < :endMs " +
            "ORDER BY minuteStart DESC"
    )
    fun observeInRangeForPatient(patientId: String, startMs: Long, endMs: Long): Flow<List<ObservationMinuteEntity>>

    @Query(
        "SELECT * FROM observation_minute " +
            "WHERE minuteStart >= :startMs AND minuteStart < :endMs " +
            "ORDER BY minuteStart DESC"
    )
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<ObservationMinuteEntity>>

    @Query("DELETE FROM observation_minute WHERE patientId = :patientId")
    suspend fun deleteForPatient(patientId: String)
}

@Dao
interface PerfSampleDao {
    @Insert
    suspend fun insert(sample: PerfSampleEntity): Long

    @Query("SELECT * FROM perf_sample WHERE sessionId = :sessionId ORDER BY t ASC")
    fun observeForSession(sessionId: String): Flow<List<PerfSampleEntity>>

    @Query("SELECT * FROM perf_sample WHERE patientId = :patientId ORDER BY t DESC LIMIT :limit")
    fun observeRecentForPatient(patientId: String, limit: Int): Flow<List<PerfSampleEntity>>

    @Query("SELECT * FROM perf_sample ORDER BY t DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<PerfSampleEntity>>

    @Query("SELECT * FROM perf_sample WHERE patientId = :patientId ORDER BY t ASC")
    suspend fun getAllForPatient(patientId: String): List<PerfSampleEntity>

    @Query("SELECT * FROM perf_sample ORDER BY t ASC")
    suspend fun getAll(): List<PerfSampleEntity>

    @Query("DELETE FROM perf_sample WHERE patientId = :patientId")
    suspend fun deleteForPatient(patientId: String)
}
