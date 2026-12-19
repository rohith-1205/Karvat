package karvat.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import karvat.app.data.AppPreferencesStore
import karvat.app.ui.theme.AmberAccent
import karvat.app.ui.theme.CoralAlert
import karvat.app.ui.theme.DarkInk
import karvat.app.ui.theme.Mint
import karvat.core.model.CarePlan
import karvat.core.model.Posture

/** Care-plan configuration screen; interval has no default and must be entered explicitly. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CarePlanScreen(
    existingPlan: CarePlan?,
    existingRotationOrder: List<Posture>,
    showCancel: Boolean,
    onSave: (CarePlan, List<Posture>) -> Unit,
    onCancel: () -> Unit = {}
) {
    var alias by remember(existingPlan) { mutableStateOf(existingPlan?.patientAlias ?: "") }
    var intervalText by remember(existingPlan) {
        mutableStateOf(existingPlan?.intervalMin?.toString() ?: "")
    }
    var graceText by remember(existingPlan) {
        mutableStateOf((existingPlan?.graceMin ?: AppPreferencesStore.DEFAULT_GRACE_MIN).toString())
    }
    var demoMode by remember(existingPlan) { mutableStateOf(existingPlan?.demoMode ?: false) }
    var rotationOrder by remember(existingRotationOrder) { mutableStateOf(existingRotationOrder) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(innerPadding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Care plan",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            Text(
                text = "Enter the turning schedule prescribed for the patient. Use a pseudonym rather than a full name.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = alias,
                onValueChange = {
                    alias = it
                    errorMessage = null
                },
                label = { Text("Patient alias (pseudonym)") },
                placeholder = { Text("e.g. Bed 2 or Guest A") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = intervalText,
                onValueChange = { input ->
                    intervalText = input.filter { it.isDigit() }
                    errorMessage = null
                },
                label = { Text("Turning interval (minutes, as written in the care plan)") },
                placeholder = { Text("Required, e.g. 120") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = graceText,
                onValueChange = { input ->
                    graceText = input.filter { it.isDigit() }
                    errorMessage = null
                },
                label = { Text("Grace window (minutes)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Demo mode",
                            style = MaterialTheme.typography.titleMedium,
                            color = AmberAccent,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "30-second interval for demonstrations instead of the care-plan minutes.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = demoMode,
                        onCheckedChange = { demoMode = it }
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Optional rotation order",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Used only to suggest the next side on the monitor screen.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (rotationOrder.isEmpty()) {
                            "None set"
                        } else {
                            rotationOrder.joinToString(" -> ") { postureDisplayLabel(it) }
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { rotationOrder = rotationOrder + Posture.SUPINE }) {
                            Text("+ Back")
                        }
                        OutlinedButton(onClick = { rotationOrder = rotationOrder + Posture.LEFT_SIDE }) {
                            Text("+ Left")
                        }
                        OutlinedButton(onClick = { rotationOrder = rotationOrder + Posture.RIGHT_SIDE }) {
                            Text("+ Right")
                        }
                        OutlinedButton(onClick = { rotationOrder = DEFAULT_ROTATION_PRESET }) {
                            Text("Back->Left->Back->Right")
                        }
                        if (rotationOrder.isNotEmpty()) {
                            OutlinedButton(onClick = { rotationOrder = emptyList() }) {
                                Text("Clear")
                            }
                        }
                    }
                }
            }

            if (errorMessage != null) {
                Text(
                    text = errorMessage!!,
                    style = MaterialTheme.typography.bodyLarge,
                    color = CoralAlert,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (showCancel) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                    ) {
                        Text("Back", maxLines = 1)
                    }
                }
                Button(
                    onClick = {
                        val trimmedAlias = alias.trim()
                        val parsedInterval = intervalText.toIntOrNull()
                        val parsedGrace = graceText.toIntOrNull()
                        when {
                            trimmedAlias.isEmpty() -> {
                                errorMessage = "Please enter a patient alias."
                            }
                            parsedInterval == null || parsedInterval <= 0 -> {
                                errorMessage = "Please enter the turning interval in minutes (> 0)."
                            }
                            parsedGrace == null || parsedGrace < 0 -> {
                                errorMessage = "Grace minutes must be 0 or greater."
                            }
                            else -> {
                                onSave(
                                    CarePlan(
                                        patientAlias = trimmedAlias,
                                        intervalMin = parsedInterval,
                                        graceMin = parsedGrace,
                                        demoMode = demoMode
                                    ),
                                    rotationOrder
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Mint,
                        contentColor = DarkInk
                    )
                ) {
                    Text(
                        text = "Save care plan",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private val DEFAULT_ROTATION_PRESET = listOf(
    Posture.SUPINE,
    Posture.LEFT_SIDE,
    Posture.SUPINE,
    Posture.RIGHT_SIDE
)

fun postureDisplayLabel(posture: Posture): String = when (posture) {
    Posture.SUPINE -> "Back"
    Posture.LEFT_SIDE -> "Left"
    Posture.RIGHT_SIDE -> "Right"
    Posture.SIDE -> "Side"
    Posture.UNCLEAR -> "Unclear"
    Posture.NO_PERSON -> "No person"
}
