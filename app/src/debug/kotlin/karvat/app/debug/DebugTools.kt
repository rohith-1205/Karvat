package karvat.app.debug

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import karvat.app.camera.CameraConfigStore
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.DarkInk

/** Debug-only settings entry button for launching the dataset recorder. */
@Composable
fun DebugSettingsButton(onOpenDataset: () -> Unit) {
    Button(
        onClick = onOpenDataset,
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AmberAccent,
            contentColor = DarkInk
        )
    ) {
        Text(
            text = "Dataset recorder (debug)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

/** Debug-only navigation target for DatasetRoute. */
@Composable
fun DebugDatasetRoute(
    configStore: CameraConfigStore,
    onBack: () -> Unit
) {
    DatasetRoute(configStore = configStore, onBack = onBack)
}
