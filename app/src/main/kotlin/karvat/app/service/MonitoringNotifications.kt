package karvat.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import karvat.app.MainActivity
import karvat.app.R
import karvat.core.care.ActiveProblem
import karvat.core.care.ProblemSeverity
import karvat.core.care.ProblemType
import karvat.core.model.Posture

/**
 * Manages Karvat's 3 notification channels with lock-screen privacy:
 * - Monitoring (LOW, ongoing, silent)
 * - Turn reminders (HIGH, sound + vibration, Yes/No caregiver actions)
 * - Problems (HIGH, operational alerts)
 *
 * Public lock-screen versions never reveal patient names or medical details.
 */
class MonitoringNotifications(context: Context) {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        val monitoringChannel = NotificationChannel(
            CHANNEL_MONITORING,
            "Monitoring",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing bedside turning watch status"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }

        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            "Turn reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Turn due alerts and detected turn confirmations"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }

        val problemChannel = NotificationChannel(
            CHANNEL_PROBLEMS,
            "Problems",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Camera blocked, phone moved, battery, and temperature alerts"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }

        manager.createNotificationChannel(monitoringChannel)
        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(problemChannel)
    }

    fun buildMonitoringNotification(
        postureLabel: String,
        nextTurnText: String
    ): Notification {
        val body = "Karvat is watching · On $postureLabel · $nextTurnText"
        val pauseIntent = serviceActionIntent(MonitoringService.ACTION_PAUSE, REQ_PAUSE)
        val openIntent = openAppIntent(REQ_OPEN_MONITORING)

        return NotificationCompat.Builder(appContext, CHANNEL_MONITORING)
            .setSmallIcon(R.drawable.ic_stat_karvat)
            .setContentTitle("Karvat")
            .setContentText(body)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion())
            .setContentIntent(openIntent)
            .addAction(0, "Pause", pauseIntent)
            .addAction(0, "Open", openIntent)
            .build()
    }

    fun notifyMonitoring(postureLabel: String, nextTurnText: String) {
        try {
            manager.notify(NOTIF_ID_MONITORING, buildMonitoringNotification(postureLabel, nextTurnText))
        } catch (_: SecurityException) {
        }
    }

    fun notifyTurnDue(level: Int, demoMode: Boolean = false, canSnooze: Boolean = true) {
        val title = if (level >= 3) "Urgent: turn overdue" else "Time to turn the patient"
        val openIntent = openAppIntent(REQ_OPEN_REMINDER)
        val builder = NotificationCompat.Builder(appContext, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_karvat)
            .setContentTitle(title)
            .setContentText("Open Karvat to record the turn.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion())
            .setContentIntent(openIntent)
            .addAction(0, "Open", openIntent)
        if (canSnooze) {
            val snoozeLabel = if (demoMode) {
                appContext.getString(R.string.snooze_btn_seconds, 10)
            } else {
                appContext.getString(R.string.snooze_btn_minutes, 5)
            }
            builder.addAction(0, snoozeLabel, serviceActionIntent(MonitoringService.ACTION_SNOOZE, REQ_SNOOZE))
        }
        try {
            manager.notify(NOTIF_ID_REMINDER, builder.build())
        } catch (_: SecurityException) {
        }
    }

    fun notifyChangeDetected(posture: Posture) {
        val sideLabel = when (posture) {
            Posture.LEFT_SIDE -> "LEFT side"
            Posture.RIGHT_SIDE -> "RIGHT side"
            Posture.SUPINE -> "BACK"
            Posture.SIDE -> "SIDE"
            else -> "new position"
        }
        val yesIntent = serviceActionIntent(MonitoringService.ACTION_CONFIRM_TURN, REQ_CONFIRM_YES)
        val noIntent = serviceActionIntent(MonitoringService.ACTION_REJECT_TURN, REQ_CONFIRM_NO)
        val openIntent = openAppIntent(REQ_OPEN_CONFIRM)

        val notification = NotificationCompat.Builder(appContext, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_karvat)
            .setContentTitle("Turn to $sideLabel detected")
            .setContentText("Did you turn the patient?")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion())
            .setContentIntent(openIntent)
            .addAction(0, "Yes, turned", yesIntent)
            .addAction(0, "No", noIntent)
            .build()
        try {
            manager.notify(NOTIF_ID_REMINDER, notification)
        } catch (_: SecurityException) {
        }
    }

    fun dismissReminder() {
        manager.cancel(NOTIF_ID_REMINDER)
    }

    fun notifyProblem(problem: ActiveProblem) {
        val openIntent = openAppIntent(REQ_OPEN_PROBLEM + problem.type.ordinal)
        val priority = when (problem.severity) {
            ProblemSeverity.URGENT -> NotificationCompat.PRIORITY_MAX
            ProblemSeverity.WARNING -> NotificationCompat.PRIORITY_HIGH
            ProblemSeverity.INFO -> NotificationCompat.PRIORITY_DEFAULT
        }
        val builder = NotificationCompat.Builder(appContext, CHANNEL_PROBLEMS)
            .setSmallIcon(R.drawable.ic_stat_karvat)
            .setContentTitle(problem.title)
            .setContentText("Turning clock is still running. Tap to review.")
            .setPriority(priority)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion())
            .setContentIntent(openIntent)
            .addAction(0, problem.action.label, openIntent)

        try {
            manager.notify(problemNotificationId(problem.type), builder.build())
        } catch (_: SecurityException) {
        }
    }

    fun dismissProblem(type: ProblemType) {
        manager.cancel(problemNotificationId(type))
    }

    fun notifyStoppedAfterReboot() {
        val openIntent = openAppIntent(REQ_OPEN_BOOT)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_PROBLEMS)
            .setSmallIcon(R.drawable.ic_stat_karvat)
            .setContentTitle("Monitoring stopped — tap to resume")
            .setContentText("The phone restarted. Open Karvat to continue watching.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion())
            .setContentIntent(openIntent)
            .build()
        try {
            manager.notify(NOTIF_ID_BOOT_STOPPED, notification)
        } catch (_: SecurityException) {
        }
    }

    /** Public lock-screen version intentionally contains zero patient names or posture details. */
    private fun buildPublicVersion(): Notification =
        NotificationCompat.Builder(appContext, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_karvat)
            .setContentTitle("Karvat: reminder")
            .setContentText("Open app to view")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

    private fun openAppIntent(requestCode: Int): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(appContext, MonitoringService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun problemNotificationId(type: ProblemType): Int =
        NOTIF_ID_PROBLEM_BASE + type.ordinal

    companion object {
        const val CHANNEL_MONITORING = "karvat_monitoring"
        const val CHANNEL_REMINDERS = "karvat_turn_reminders"
        const val CHANNEL_PROBLEMS = "karvat_problems"

        const val NOTIF_ID_MONITORING = 1001
        const val NOTIF_ID_REMINDER = 1002
        const val NOTIF_ID_BOOT_STOPPED = 1003
        private const val NOTIF_ID_PROBLEM_BASE = 2000

        private const val REQ_PAUSE = 101
        private const val REQ_OPEN_MONITORING = 102
        private const val REQ_OPEN_REMINDER = 103
        private const val REQ_OPEN_CONFIRM = 104
        private const val REQ_CONFIRM_YES = 105
        private const val REQ_CONFIRM_NO = 106
        private const val REQ_OPEN_BOOT = 107
        private const val REQ_SNOOZE = 108
        private const val REQ_OPEN_PROBLEM = 200
    }
}
