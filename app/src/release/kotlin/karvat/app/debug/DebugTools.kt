package karvat.app.debug

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import karvat.app.camera.CameraConfigStore
import karvat.app.care.MonitorViewModel
import karvat.app.data.AppPreferencesStore

/** Compile-time flag distinguishing debug from release builds without BuildConfig. */
const val IS_DEBUG_BUILD = false

/** Release stub: dataset tools are compiled out of release builds. */
@Composable
fun DebugSettingsButton(onOpenDataset: () -> Unit) = Unit

/** Release stub: trial logger is compiled out of release builds. */
@Composable
fun DebugTrialsButton(onOpenTrials: () -> Unit) = Unit

/** Release stub: immediately returns if somehow navigated to in release. */
@Composable
fun DebugDatasetRoute(
    configStore: CameraConfigStore,
    onBack: () -> Unit
) {
    LaunchedEffect(Unit) { onBack() }
}

/** Release stub: immediately returns if somehow navigated to in release. */
@Composable
fun DebugTrialsRoute(
    viewModel: MonitorViewModel,
    preferencesStore: AppPreferencesStore,
    onBack: () -> Unit
) {
    LaunchedEffect(Unit) { onBack() }
}
