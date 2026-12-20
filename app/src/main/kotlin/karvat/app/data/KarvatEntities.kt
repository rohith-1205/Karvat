package karvat.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "session")
data class SessionEntity(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val endedAt: Long?,
    val cameraConfigJson: String,
    val poseBackend: String,
    val demoMode: Boolean
)

@Entity(tableName = "care_event")
data class CareEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val patientId: String = LEGACY_PATIENT_ID,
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

@Entity(tableName = "alert")
data class AlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val patientId: String = LEGACY_PATIENT_ID,
    val dueAt: Long,
    val firedAt: Long,
    val level: Int,
    val ackAt: Long?,
    val snoozedUntil: Long?
)

@Entity(
    tableName = "observation_minute",
    primaryKeys = ["sessionId", "minuteStart"]
)
data class ObservationMinuteEntity(
    val sessionId: String,
    val minuteStart: Long,
    val patientId: String = LEGACY_PATIENT_ID,
    val nSupine: Int,
    val nLeft: Int,
    val nRight: Int,
    val nSide: Int,
    val nUnclear: Int,
    val nNone: Int,
    val meanConfidence: Float,
    val p50InferenceMs: Int
)

@Entity(tableName = "perf_sample")
data class PerfSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val patientId: String = LEGACY_PATIENT_ID,
    val t: Long,
    val batteryPct: Int,
    val isCharging: Boolean = false,
    val batteryTempC: Float,
    val thermalStatus: Int,
    val thermalStatusName: String = "n/a",
    val p50Ms: Int,
    val p95Ms: Int,
    val backend: String,
    val sampleMs: Long
)
