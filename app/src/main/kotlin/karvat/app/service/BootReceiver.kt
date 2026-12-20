package karvat.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Posts a reminder after device reboot without ever auto-starting the camera in background.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        MonitoringNotifications(context).notifyStoppedAfterReboot()
    }
}
