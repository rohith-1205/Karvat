package karvat.core.care

import karvat.core.Config

/** Runtime failure conditions handled by Karvat without stopping the turning clock. */
enum class FailureKind {
    CAMERA_BUSY,
    CAMERA_DISCONNECTED,
    CAMERA_PERMISSION_MISSING,
    GPU_DELEGATE_FAILED,
    THERMAL_SEVERE_PLUS,
    APP_NOT_VISIBLE
}

/** Deterministic action plan returned by [FailurePolicy.decide]. */
data class FailureAction(
    val enterViewLost: Boolean = false,
    val statusMessage: String? = null,
    val retryEveryMs: Long? = null,
    val fallbackToCpu: Boolean = false,
    val pauseInferenceMs: Long? = null,
    val pauseSource: Boolean = false,
    val historyPausedNote: String? = null,
    val speakOnce: Boolean = false,
    val recalibrateOnReturn: Boolean = false
)

/** Pure decision table mapping each camera/runtime failure to a safe recovery action. */
object FailurePolicy {

    fun decide(kind: FailureKind): FailureAction = when (kind) {
        FailureKind.CAMERA_BUSY -> FailureAction(
            enterViewLost = true,
            statusMessage = "Camera busy",
            retryEveryMs = Config.CAMERA_RETRY_MS
        )

        FailureKind.CAMERA_DISCONNECTED -> FailureAction(
            enterViewLost = true,
            statusMessage = "Camera unavailable",
            retryEveryMs = Config.CAMERA_RETRY_MS
        )

        FailureKind.CAMERA_PERMISSION_MISSING -> FailureAction(
            enterViewLost = false,
            statusMessage = "Camera permission needed",
            retryEveryMs = null,
            speakOnce = true
        )

        FailureKind.GPU_DELEGATE_FAILED -> FailureAction(
            fallbackToCpu = true,
            statusMessage = "GPU unavailable — running on CPU"
        )

        FailureKind.THERMAL_SEVERE_PLUS -> FailureAction(
            enterViewLost = true,
            statusMessage = "Paused: phone hot",
            pauseInferenceMs = Config.THERMAL_SEVERE_PAUSE_MS,
            pauseSource = true,
            speakOnce = true
        )

        FailureKind.APP_NOT_VISIBLE -> FailureAction(
            enterViewLost = true,
            statusMessage = "Camera off: app not visible",
            pauseSource = true,
            historyPausedNote = "Camera off: app not visible",
            speakOnce = true,
            recalibrateOnReturn = false
        )
    }
}
