package karvat.app.service

/**
 * Pure dispatcher routing notification action strings to the exact same callbacks
 * invoked by the in-app MonitorScreen buttons.
 */
object NotificationActionHandler {
    const val ACTION_CONFIRM_TURN = "karvat.app.action.CONFIRM_TURN"
    const val ACTION_REJECT_TURN = "karvat.app.action.REJECT_TURN"
    const val ACTION_SNOOZE = "karvat.app.action.SNOOZE"
    const val ACTION_PAUSE = "karvat.app.action.PAUSE"
    const val ACTION_STOP = "karvat.app.action.STOP"

    fun dispatch(
        action: String?,
        onConfirm: () -> Unit,
        onReject: () -> Unit,
        onSnooze: () -> Unit = {},
        onPause: () -> Unit,
        onStop: () -> Unit
    ): Boolean = when (action) {
        ACTION_CONFIRM_TURN -> {
            onConfirm()
            true
        }
        ACTION_REJECT_TURN -> {
            onReject()
            true
        }
        ACTION_SNOOZE -> {
            onSnooze()
            true
        }
        ACTION_PAUSE -> {
            onPause()
            true
        }
        ACTION_STOP -> {
            onStop()
            true
        }
        else -> false
    }
}
