package karvat.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import karvat.app.camera.CameraConfigStore
import karvat.app.ui.CalibrateRoute
import karvat.app.ui.DebugPoseRoute
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.KarvatTheme
import karvat.app.ui.theme.Mint

private enum class HomeScreenRoute {
    HOME,
    CALIBRATE,
    POSE_DEBUG
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val deepTealArgb = AndroidColor.rgb(0x0F, 0x2A, 0x2E)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(deepTealArgb),
            navigationBarStyle = SystemBarStyle.dark(deepTealArgb)
        )
        setContent {
            KarvatTheme {
                val configStore = remember(applicationContext) {
                    CameraConfigStore(applicationContext)
                }
                var route by remember { mutableStateOf(HomeScreenRoute.HOME) }
                when (route) {
                    HomeScreenRoute.HOME -> KarvatHomePlaceholder(
                        onOpenCalibrate = { route = HomeScreenRoute.CALIBRATE },
                        onOpenPoseDebug = { route = HomeScreenRoute.POSE_DEBUG }
                    )
                    HomeScreenRoute.CALIBRATE -> CalibrateRoute(
                        configStore = configStore,
                        onBack = { route = HomeScreenRoute.HOME }
                    )
                    HomeScreenRoute.POSE_DEBUG -> DebugPoseRoute(
                        configStore = configStore,
                        onBack = { route = HomeScreenRoute.HOME }
                    )
                }
            }
        }
    }
}

@Composable
fun KarvatHomePlaceholder(
    modifier: Modifier = Modifier,
    onOpenCalibrate: () -> Unit = {},
    onOpenPoseDebug: () -> Unit = {}
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            StatusPill(
                label = "ON-DEVICE · NO INTERNET · NO IMAGES SAVED",
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Karvat",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Bedside turning companion for caregivers.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Ready for setup",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Care schedule, posture observation, and caregiver confirmation will connect here.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(
                            label = "Schedule",
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                        StatusPill(
                            label = "Alert ready",
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onOpenCalibrate,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Mint,
                            contentColor = DarkInk
                        )
                    ) {
                        Text(text = "Calibrate")
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenPoseDebug,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = "Pose debug")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            color = contentColor
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun KarvatHomePlaceholderPreview() {
    KarvatTheme {
        KarvatHomePlaceholder()
    }
}
