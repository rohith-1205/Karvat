package karvat.app.platform

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import karvat.app.data.PerfSampleEntity
import karvat.core.care.ThermalLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Live snapshot rendered on StatsScreen and consumed by ThermalGovernor / Trial logger. */
data class PerfSnapshot(
    val p50Ms: Int = 0,
    val p95Ms: Int = 0,
    val samplesPerMin: Int = 0,
    val backend: String = "CPU",
    val sampleMs: Long = 5000L,
    val batteryPct: Int = 0,
    val isCharging: Boolean = false,
    val batteryTempC: Float = 0f,
    val thermalStatusCode: Int = -1,
    val thermalLevel: ThermalLevel = ThermalLevel.UNKNOWN,
    val drainResult: DrainResult = DrainResult.InsufficientData,
    val thermalBanner: String? = null
)

/**
 * Collects bounded per-inference timings, battery telemetry, and device thermal status,
 * emitting 60-second [PerfSampleEntity] rows without retaining frames or unbounded history.
 */
class PerfMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val batteryManager = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val lock = Any()
    private val minuteLatencies = ArrayList<Int>(MAX_WINDOW_LATENCIES)
    private val rollingLatencies = ArrayDeque<Pair<Long, Int>>(MAX_WINDOW_LATENCIES)
    private val sessionSamplePoints = ArrayList<PerfSamplePoint>(MAX_SESSION_POINTS)

    private var currentBackend = "CPU"
    private var currentSampleMs = 5000L
    private var currentThermalBanner: String? = null

    private val _snapshot = MutableStateFlow(PerfSnapshot())
    val snapshot: StateFlow<PerfSnapshot> = _snapshot.asStateFlow()

    fun resetSession() {
        synchronized(lock) {
            minuteLatencies.clear()
            rollingLatencies.clear()
            sessionSamplePoints.clear()
        }
        refreshSnapshot(nowMs = System.currentTimeMillis())
    }

    fun updateRuntimeConfig(backend: String, sampleMs: Long, thermalBanner: String?) {
        synchronized(lock) {
            currentBackend = backend
            currentSampleMs = sampleMs
            currentThermalBanner = thermalBanner
        }
        refreshSnapshot(nowMs = System.currentTimeMillis())
    }

    /** Records one inference wall-clock duration in milliseconds into bounded rolling buffers. */
    fun recordInference(inferenceMs: Int, backend: String, nowMs: Long = System.currentTimeMillis()) {
        val clamped = inferenceMs.coerceAtLeast(0)
        synchronized(lock) {
            currentBackend = backend
            if (minuteLatencies.size < MAX_WINDOW_LATENCIES) {
                minuteLatencies.add(clamped)
            }
            if (rollingLatencies.size >= MAX_WINDOW_LATENCIES) {
                rollingLatencies.removeFirst()
            }
            rollingLatencies.addLast(nowMs to clamped)
            while (rollingLatencies.isNotEmpty() && nowMs - rollingLatencies.first().first > ONE_MINUTE_MS) {
                rollingLatencies.removeFirst()
            }
        }
        refreshSnapshot(nowMs)
    }

    /** Captures a 60-second [PerfSampleEntity] row, resets the minute latency bucket, and refreshes state. */
    fun captureSampleEntity(
        sessionId: String,
        nowMs: Long = System.currentTimeMillis()
    ): PerfSampleEntity {
        val telemetry = readDeviceTelemetry()
        val (p50, p95, backend, sampleMs, drain) = synchronized(lock) {
            val sourceList = if (minuteLatencies.isNotEmpty()) {
                minuteLatencies.toList()
            } else {
                rollingLatencies.map { it.second }
            }
            val p50Val = PerfAnalytics.percentile(sourceList, 50)
            val p95Val = PerfAnalytics.percentile(sourceList, 95)
            minuteLatencies.clear()

            if (sessionSamplePoints.size >= MAX_SESSION_POINTS) {
                sessionSamplePoints.removeAt(0)
            }
            sessionSamplePoints.add(
                PerfSamplePoint(
                    tMs = nowMs,
                    batteryPct = telemetry.batteryPct,
                    isCharging = telemetry.isCharging,
                    batteryTempC = telemetry.batteryTempC,
                    thermalLevel = telemetry.thermalLevel
                )
            )
            val computedDrain = PerfAnalytics.computeBatteryDrain(sessionSamplePoints)
            SampleMetrics(p50Val, p95Val, currentBackend, currentSampleMs, computedDrain)
        }

        _snapshot.value = _snapshot.value.copy(
            p50Ms = p50,
            p95Ms = p95,
            backend = backend,
            sampleMs = sampleMs,
            batteryPct = telemetry.batteryPct,
            isCharging = telemetry.isCharging,
            batteryTempC = telemetry.batteryTempC,
            thermalStatusCode = telemetry.thermalStatusCode,
            thermalLevel = telemetry.thermalLevel,
            drainResult = drain,
            thermalBanner = currentThermalBanner
        )

        return PerfSampleEntity(
            sessionId = sessionId,
            t = nowMs,
            batteryPct = telemetry.batteryPct,
            isCharging = telemetry.isCharging,
            batteryTempC = telemetry.batteryTempC,
            thermalStatus = telemetry.thermalStatusCode,
            thermalStatusName = telemetry.thermalLevel.label,
            p50Ms = p50,
            p95Ms = p95,
            backend = backend,
            sampleMs = sampleMs
        )
    }

    /** Refreshes device telemetry and rolling window metrics for StatsScreen without inserting a DB row. */
    fun refreshSnapshot(nowMs: Long = System.currentTimeMillis()): PerfSnapshot {
        val telemetry = readDeviceTelemetry()
        val computed = synchronized(lock) {
            while (rollingLatencies.isNotEmpty() && nowMs - rollingLatencies.first().first > ONE_MINUTE_MS) {
                rollingLatencies.removeFirst()
            }
            val recent = rollingLatencies.map { it.second }
            val p50 = PerfAnalytics.percentile(recent, 50)
            val p95 = PerfAnalytics.percentile(recent, 95)
            val drain = PerfAnalytics.computeBatteryDrain(sessionSamplePoints)
            Triple(p50, p95, recent.size) to drain
        }

        val (metrics, drain) = computed
        val snap = PerfSnapshot(
            p50Ms = metrics.first,
            p95Ms = metrics.second,
            samplesPerMin = metrics.third,
            backend = currentBackend,
            sampleMs = currentSampleMs,
            batteryPct = telemetry.batteryPct,
            isCharging = telemetry.isCharging,
            batteryTempC = telemetry.batteryTempC,
            thermalStatusCode = telemetry.thermalStatusCode,
            thermalLevel = telemetry.thermalLevel,
            drainResult = drain,
            thermalBanner = currentThermalBanner
        )
        _snapshot.value = snap
        return snap
    }

    fun readDeviceTelemetry(): DeviceTelemetry {
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val propCapacity = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
        val levelPct = propCapacity ?: run {
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
        }

        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargingByBm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            batteryManager?.isCharging == true
        } else {
            false
        }
        val isCharging = chargingByBm || plugged != 0

        val rawTempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val batteryTempC = rawTempTenths / 10.0f

        val thermalCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            powerManager.currentThermalStatus
        } else {
            -1
        }
        val thermalLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PerfAnalytics.mapThermalStatus(thermalCode)
        } else {
            ThermalLevel.UNKNOWN
        }

        return DeviceTelemetry(
            batteryPct = levelPct,
            isCharging = isCharging,
            batteryTempC = batteryTempC,
            thermalStatusCode = thermalCode,
            thermalLevel = thermalLevel
        )
    }

    data class DeviceTelemetry(
        val batteryPct: Int,
        val isCharging: Boolean,
        val batteryTempC: Float,
        val thermalStatusCode: Int,
        val thermalLevel: ThermalLevel
    )

    private data class SampleMetrics(
        val p50: Int,
        val p95: Int,
        val backend: String,
        val sampleMs: Long,
        val drain: DrainResult
    )

    private companion object {
        const val ONE_MINUTE_MS = 60_000L
        const val MAX_WINDOW_LATENCIES = 300
        const val MAX_SESSION_POINTS = 1_440
    }
}
