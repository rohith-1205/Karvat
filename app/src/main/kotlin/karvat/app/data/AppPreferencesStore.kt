package karvat.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import karvat.core.model.CarePlan
import karvat.core.model.Posture
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_preferences"
)

/** Selected observation input source. */
enum class InputSourceMode {
    CAMERA,
    FAKE
}

/** Snapshot of onboarding, care plan, and monitoring preferences stored in DataStore. */
data class AppPreferences(
    val consentAcceptedAtMs: Long? = null,
    val carePlan: CarePlan? = null,
    val rotationOrder: List<Posture> = emptyList(),
    val hasCalibrated: Boolean = false,
    val sourceMode: InputSourceMode = InputSourceMode.CAMERA
) {
    val hasConsent: Boolean
        get() = consentAcceptedAtMs != null
}

/** Persists consent timestamp, CarePlan, optional rotation order, calibration flag, and input source. */
class AppPreferencesStore(private val context: Context) {

    val preferencesFlow: Flow<AppPreferences> = context.appPreferencesDataStore.data.map { prefs ->
        val consentAt = prefs[KEY_CONSENT_AT_MS]
        val alias = prefs[KEY_PATIENT_ALIAS]
        val intervalMin = prefs[KEY_INTERVAL_MIN]
        val graceMin = prefs[KEY_GRACE_MIN] ?: DEFAULT_GRACE_MIN
        val demoMode = prefs[KEY_DEMO_MODE] ?: false

        val plan = if (!alias.isNullOrBlank() && intervalMin != null && intervalMin > 0) {
            CarePlan(
                patientAlias = alias,
                intervalMin = intervalMin,
                graceMin = graceMin.coerceAtLeast(0),
                demoMode = demoMode
            )
        } else {
            null
        }

        val order = decodeRotationOrder(prefs[KEY_ROTATION_ORDER])
        val sourceMode = when (prefs[KEY_SOURCE_MODE]) {
            InputSourceMode.FAKE.name -> InputSourceMode.FAKE
            else -> InputSourceMode.CAMERA
        }

        AppPreferences(
            consentAcceptedAtMs = consentAt,
            carePlan = plan,
            rotationOrder = order,
            hasCalibrated = prefs[KEY_HAS_CALIBRATED] ?: false,
            sourceMode = sourceMode
        )
    }

    suspend fun saveConsentAccepted(timestampMs: Long) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_CONSENT_AT_MS] = timestampMs
        }
    }

    suspend fun saveCarePlan(plan: CarePlan, rotationOrder: List<Posture>) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_PATIENT_ALIAS] = plan.patientAlias.trim()
            prefs[KEY_INTERVAL_MIN] = plan.intervalMin
            prefs[KEY_GRACE_MIN] = plan.graceMin
            prefs[KEY_DEMO_MODE] = plan.demoMode
            prefs[KEY_ROTATION_ORDER] = encodeRotationOrder(rotationOrder)
        }
    }

    suspend fun setDemoMode(enabled: Boolean) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_DEMO_MODE] = enabled
        }
    }

    suspend fun markCalibrated() {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_HAS_CALIBRATED] = true
        }
    }

    suspend fun setSourceMode(mode: InputSourceMode) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_SOURCE_MODE] = mode.name
        }
    }

    private fun encodeRotationOrder(order: List<Posture>): String =
        order.filter { it.isValid }.joinToString(separator = ",") { it.name }

    private fun decodeRotationOrder(raw: String?): List<Posture> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").mapNotNull { token ->
            Posture.entries.firstOrNull { it.name == token.trim() }?.takeIf { it.isValid }
        }
    }

    companion object {
        const val DEFAULT_GRACE_MIN = 15

        private val KEY_CONSENT_AT_MS = longPreferencesKey("consent_accepted_at_ms")
        private val KEY_PATIENT_ALIAS = stringPreferencesKey("patient_alias")
        private val KEY_INTERVAL_MIN = intPreferencesKey("interval_min")
        private val KEY_GRACE_MIN = intPreferencesKey("grace_min")
        private val KEY_DEMO_MODE = booleanPreferencesKey("demo_mode")
        private val KEY_ROTATION_ORDER = stringPreferencesKey("rotation_order")
        private val KEY_HAS_CALIBRATED = booleanPreferencesKey("has_calibrated")
        private val KEY_SOURCE_MODE = stringPreferencesKey("source_mode")
    }
}
