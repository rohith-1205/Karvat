package karvat.app.data

import karvat.core.model.Posture
import karvat.core.model.PostureObservation

/**
 * Aggregates per-frame [PostureObservation]s into 1-minute summaries so the database
 * never stores high-frequency frame rows.
 */
class ObservationAggregator(
    private val sessionId: String,
    private val patientId: String = LEGACY_PATIENT_ID
) {

    private var activeMinuteStart: Long? = null
    private var nSupine = 0
    private var nLeft = 0
    private var nRight = 0
    private var nSide = 0
    private var nUnclear = 0
    private var nNone = 0
    private var confidenceSum = 0.0
    private val inferenceTimes = mutableListOf<Int>()

    /**
     * Adds [observation] to the active minute bucket.
     * Returns a completed [ObservationMinuteEntity] whenever the minute rolls over.
     */
    @Synchronized
    fun add(observation: PostureObservation): ObservationMinuteEntity? {
        val minuteStart = (observation.timeMs / MINUTE_MS) * MINUTE_MS
        var completed: ObservationMinuteEntity? = null

        val currentMinute = activeMinuteStart
        if (currentMinute != null && minuteStart != currentMinute) {
            completed = buildAndReset(currentMinute)
        }

        if (activeMinuteStart == null) {
            activeMinuteStart = minuteStart
        }

        when (observation.posture) {
            Posture.SUPINE -> nSupine++
            Posture.LEFT_SIDE -> nLeft++
            Posture.RIGHT_SIDE -> nRight++
            Posture.SIDE -> nSide++
            Posture.UNCLEAR -> nUnclear++
            Posture.NO_PERSON -> nNone++
        }
        confidenceSum += observation.confidence
        inferenceTimes.add(observation.inferenceMs)
        return completed
    }

    /** Flushes the currently open minute bucket (e.g. on pause or session stop). */
    @Synchronized
    fun flush(): ObservationMinuteEntity? {
        val currentMinute = activeMinuteStart ?: return null
        return buildAndReset(currentMinute)
    }

    private fun buildAndReset(minuteStart: Long): ObservationMinuteEntity? {
        val total = nSupine + nLeft + nRight + nSide + nUnclear + nNone
        val result = if (total > 0) {
            val sortedInference = inferenceTimes.sorted()
            val p50 = sortedInference[sortedInference.size / 2]
            ObservationMinuteEntity(
                sessionId = sessionId,
                minuteStart = minuteStart,
                patientId = patientId,
                nSupine = nSupine,
                nLeft = nLeft,
                nRight = nRight,
                nSide = nSide,
                nUnclear = nUnclear,
                nNone = nNone,
                meanConfidence = (confidenceSum / total).toFloat(),
                p50InferenceMs = p50
            )
        } else {
            null
        }
        activeMinuteStart = null
        nSupine = 0
        nLeft = 0
        nRight = 0
        nSide = 0
        nUnclear = 0
        nNone = 0
        confidenceSum = 0.0
        inferenceTimes.clear()
        return result
    }

    companion object {
        const val MINUTE_MS = 60_000L
    }
}
