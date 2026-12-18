package karvat.app.debug

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import karvat.app.camera.CameraConfigStore

/** Release stub: dataset tools are compiled out of release builds. */
@Composable
fun DebugSettingsButton(onOpenDataset: () -> Unit) = Unit

/** Release stub: immediately returns if somehow navigated to in release. */
@Composable
fun DebugDatasetRoute(
    configStore: CameraConfigStore,
    onBack: () -> Unit
) {
    LaunchedEffect(Unit) { onBack() }
}
