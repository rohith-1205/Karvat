package karvat.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** About screen with medical-device disclaimer, privacy guarantee, model status, and attributions. */
@Composable
fun AboutScreen(
    versionName: String = "1.0.0",
    modelStatus: String = "Rules v0",
    modelReason: String = "No volunteer-trained LR model passed ModelPolicy; using deterministic Rules v0.",
    onBack: () -> Unit
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "About Karvat",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Version $versionName",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )

            AboutCard(
                title = "What Karvat is",
                body = "Private, on-device Android turning assistant that helps caregivers keep bedridden patients on schedule.\n\nNot a medical device; supports an existing care plan."
            )

            AboutCard(
                title = "Privacy guarantee",
                body = "All pose estimation runs on-device. Karvat has no INTERNET permission, never saves camera frames to disk, and uses only offline voices installed on this phone."
            )

            AboutCard(
                title = "Active model",
                body = "Status: $modelStatus\nReason: $modelReason"
            )

            AboutCard(
                title = "Open-source attributions",
                body = "• MediaPipe Tasks Vision & pose_landmarker_lite.task — Apache 2.0\n" +
                    "• AndroidX CameraX, Room, Compose, Lifecycle, DataStore — Apache 2.0\n" +
                    "• Kotlin & kotlinx.coroutines — Apache 2.0\n" +
                    "• JUnit 5 — Eclipse Public License 2.0"
            )

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Back from About screen" }
            ) {
                Text("Back")
            }
        }
    }
}

@Composable
private fun AboutCard(title: String, body: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
