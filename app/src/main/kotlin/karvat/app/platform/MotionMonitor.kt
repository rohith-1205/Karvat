package karvat.app.platform

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import karvat.core.posture.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.sqrt

/** One low-power batched motion sample fed to [karvat.core.care.ProblemMonitor]. */
data class MotionReading(
    val significantMotion: Boolean,
    val linearAccelVariance: Float,
    val gravity: Vec3?,
    val atMs: Long
)

/**
 * Low-power batched sensor listener for PHONE_MOVED detection.
 * Uses only accelerometer/gravity, linear acceleration (or high-pass estimate), and the
 * significant-motion trigger sensor — no ACTIVITY_RECOGNITION permission is needed.
 */
class MotionMonitor(
    context: Context,
    private val onReading: (MotionReading) -> Unit
) : SensorEventListener {

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val linearAccelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val sigMotionSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

    private val accelWindow = ArrayDeque<Float>(VARIANCE_WINDOW)
    private val _latestGravity = MutableStateFlow<Vec3?>(null)
    val latestGravity: StateFlow<Vec3?> = _latestGravity.asStateFlow()

    @Volatile
    private var pendingSignificantMotion = false

    @Volatile
    private var started = false

    private var lastGravityEst: FloatArray? = null

    private val triggerListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            pendingSignificantMotion = true
            // Re-arm one-shot significant motion sensor while monitoring is active.
            if (started) {
                requestSignificantMotion()
            }
        }
    }

    fun start() {
        if (started || sensorManager == null) return
        started = true

        val primaryGravity = gravitySensor ?: accelSensor
        if (primaryGravity != null) {
            sensorManager.registerListener(
                this,
                primaryGravity,
                SensorManager.SENSOR_DELAY_NORMAL,
                BATCH_LATENCY_US
            )
        }
        if (linearAccelSensor != null) {
            sensorManager.registerListener(
                this,
                linearAccelSensor,
                SensorManager.SENSOR_DELAY_NORMAL,
                BATCH_LATENCY_US
            )
        }
        requestSignificantMotion()
    }

    fun stop() {
        if (!started || sensorManager == null) return
        started = false
        sensorManager.unregisterListener(this)
        sigMotionSensor?.let {
            try {
                sensorManager.cancelTriggerSensor(triggerListener, it)
            } catch (_: Throwable) {
            }
        }
        accelWindow.clear()
        pendingSignificantMotion = false
    }

    /** Returns a single gravity snapshot if available (used when saving calibration). */
    fun currentGravitySnapshot(): Vec3? = _latestGravity.value

    private fun requestSignificantMotion() {
        val sensor = sigMotionSensor ?: return
        try {
            sensorManager?.requestTriggerSensor(triggerListener, sensor)
        } catch (_: Throwable) {
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !started) return
        val values = event.values
        if (values.size < 3) return

        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                _latestGravity.value = Vec3(values[0], values[1], values[2])
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val est = lastGravityEst ?: floatArrayOf(values[0], values[1], values[2]).also {
                    lastGravityEst = it
                }
                val alpha = 0.85f
                est[0] = alpha * est[0] + (1f - alpha) * values[0]
                est[1] = alpha * est[1] + (1f - alpha) * values[1]
                est[2] = alpha * est[2] + (1f - alpha) * values[2]
                _latestGravity.value = Vec3(est[0], est[1], est[2])

                // Fall back to high-pass accelerometer magnitude if no dedicated linear-accel sensor exists.
                if (linearAccelSensor == null) {
                    val lx = values[0] - est[0]
                    val ly = values[1] - est[1]
                    val lz = values[2] - est[2]
                    pushLinearMagnitudeAndEmit(sqrt(lx * lx + ly * ly + lz * lz))
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val mag = sqrt(values[0] * values[0] + values[1] * values[1] + values[2] * values[2])
                pushLinearMagnitudeAndEmit(mag)
            }
        }
    }

    private fun pushLinearMagnitudeAndEmit(mag: Float) {
        if (accelWindow.size >= VARIANCE_WINDOW) {
            accelWindow.removeFirst()
        }
        accelWindow.addLast(mag)
        val variance = computeVariance(accelWindow)
        val sig = pendingSignificantMotion
        pendingSignificantMotion = false
        onReading(
            MotionReading(
                significantMotion = sig,
                linearAccelVariance = variance,
                gravity = _latestGravity.value,
                atMs = System.currentTimeMillis()
            )
        )
    }

    private fun computeVariance(samples: Collection<Float>): Float {
        if (samples.size < 2) return 0f
        var sum = 0f
        for (v in samples) sum += v
        val mean = sum / samples.size
        var sq = 0f
        for (v in samples) {
            val d = abs(v - mean)
            sq += d * d
        }
        return sq / samples.size
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val VARIANCE_WINDOW = 10
        // 500 ms max report latency allows sensor hub batching for low power draw.
        const val BATCH_LATENCY_US = 500_000
    }
}
