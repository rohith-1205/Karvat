package karvat.app.ui

import karvat.app.data.InputSourceMode

/**
 * Visibility and enforcement rules for the simulated Fake posture input source.
 * [karvat.app.pose.FakePostureSource] remains in main source for unit tests, while release
 * builds hide "Fake input" in Settings and force [InputSourceMode.CAMERA].
 */
object InputSourcePolicy {

    fun showFakeInputOption(isDebugBuild: Boolean): Boolean = isDebugBuild

    fun effectiveSourceMode(
        requested: InputSourceMode,
        isDebugBuild: Boolean
    ): InputSourceMode =
        if (isDebugBuild) requested else InputSourceMode.CAMERA
}
