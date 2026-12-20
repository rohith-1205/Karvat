package karvat.app.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import karvat.app.care.MonitoringSessionHost
import karvat.core.care.CareStateType
import karvat.core.model.Posture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground camera service keeping Karvat's single CameraX binding, CareEngine,
 * alerts, offline voice, sensors, and notifications alive when apps switch or screen locks.
 *
 * Always started from the foreground (required by Android 14+ camera foreground service rules).
 */
class MonitoringService : LifecycleService() {

    private lateinit var notifications: MonitoringNotifications
    private lateinit var host: MonitoringSessionHost
    private var notificationLoopJob: Job? = null
    private var lastNotificationUpdateMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        notifications = MonitoringNotifications(this)
        host = MonitoringSessionHost.getInstance(applicationContext)
        _isRunning.value = true
        host.attachNotifications(notifications)
        host.attachServiceLifecycle(this)
        host.startMotionMonitoring()
        startMonitoringNotificationLoop()
        Log.i(TAG, "MonitoringService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val initialNotif = notifications.buildMonitoringNotification(
            postureLabel = formatPosture(host.careState.value.currentPosture),
            nextTurnText = formatNextTurn(host.careState.value.dueAt, host.careState.value.type)
        )
        promoteToForeground(initialNotif)

        val handled = NotificationActionHandler.dispatch(
            action = intent?.action,
            onConfirm = {
                host.confirm()
                notifications.dismissReminder()
            },
            onReject = {
                host.reject()
                notifications.dismissReminder()
            },
            onSnooze = {
                val demo = host.careState.value.demoMode
                val durMs = karvat.core.care.CareConfig.snoozeShortMs(demo)
                host.snoozeForMs(durMs)
                updateOngoingNotification(force = true)
            },
            onPause = {
                host.pause("Paused from notification")
                stopMonitoringAndSelf()
            },
            onStop = {
                stopMonitoringAndSelf()
            }
        )
        if (!handled) {
            updateOngoingNotification(force = true)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        notificationLoopJob?.cancel()
        notificationLoopJob = null
        host.stopMotionMonitoring()
        host.detachServiceLifecycle()
        host.attachNotifications(null)
        _isRunning.value = false
        Log.i(TAG, "MonitoringService destroyed")
        super.onDestroy()
    }

    private fun promoteToForeground(notification: android.app.Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    MonitoringNotifications.NOTIF_ID_MONITORING,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                )
            } else {
                startForeground(MonitoringNotifications.NOTIF_ID_MONITORING, notification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to start camera foreground service", t)
            stopSelf()
        }
    }

    private fun startMonitoringNotificationLoop() {
        notificationLoopJob?.cancel()
        notificationLoopJob = lifecycleScope.launch {
            while (isActive) {
                updateOngoingNotification(force = false)
                delay(NOTIFICATION_UPDATE_INTERVAL_MS)
            }
        }
    }

    private fun updateOngoingNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < NOTIFICATION_UPDATE_INTERVAL_MS) return
        lastNotificationUpdateMs = now
        val state = host.careState.value
        notifications.notifyMonitoring(
            postureLabel = formatPosture(state.currentPosture),
            nextTurnText = formatNextTurn(state.dueAt, state.type, state.snoozedUntil)
        )
    }

    private fun stopMonitoringAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun formatPosture(posture: Posture): String = when (posture) {
        Posture.SUPINE -> "BACK"
        Posture.LEFT_SIDE -> "LEFT"
        Posture.RIGHT_SIDE -> "RIGHT"
        Posture.SIDE -> "SIDE"
        Posture.UNCLEAR -> "UNCLEAR"
        Posture.NO_PERSON -> "NO PERSON"
    }

    private fun formatNextTurn(
        dueAtMs: Long,
        stateType: CareStateType,
        snoozedUntilMs: Long? = null
    ): String {
        val now = System.currentTimeMillis()
        if (snoozedUntilMs != null && now < snoozedUntilMs) {
            val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(snoozedUntilMs))
            return "Snoozed · reminding again at $fmt"
        }
        if (stateType == CareStateType.PAUSED) return "paused"
        if (stateType == CareStateType.SETUP || dueAtMs <= 0L) return "starting..."
        val remainingMs = dueAtMs - now
        if (remainingMs <= 0L) return "turn due now"
        val totalMin = (remainingMs + 59_999L) / 60_000L
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return if (hours > 0L) "next turn in ${hours}h ${mins}m" else "next turn in ${mins}m"
    }

    companion object {
        private const val TAG = "MonitoringService"
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 15_000L

        const val ACTION_CONFIRM_TURN = NotificationActionHandler.ACTION_CONFIRM_TURN
        const val ACTION_REJECT_TURN = NotificationActionHandler.ACTION_REJECT_TURN
        const val ACTION_SNOOZE = NotificationActionHandler.ACTION_SNOOZE
        const val ACTION_PAUSE = NotificationActionHandler.ACTION_PAUSE
        const val ACTION_STOP = NotificationActionHandler.ACTION_STOP

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, MonitoringService::class.java)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            if (!_isRunning.value) return
            context.applicationContext.stopService(
                Intent(context.applicationContext, MonitoringService::class.java)
            )
        }
    }
}
