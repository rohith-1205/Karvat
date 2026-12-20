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
import karvat.app.platform.VoiceLanguage
import karvat.app.pose.PostureModelChoice
import karvat.core.care.CareStateType
import karvat.core.care.TurnConfirmationMode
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

/** Snapshot of onboarding, care plan, voice, and monitoring preferences stored in DataStore. */
data class AppPreferences(
    val consentAcceptedAtMs: Long? = null,
    val carePlan: CarePlan? = null,
    val rotationOrder: List<Posture> = emptyList(),
    val hasCalibrated: Boolean = false,
    val sourceMode: InputSourceMode = InputSourceMode.CAMERA,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ENGLISH,
    val postureModelChoice: PostureModelChoice? = null,
    val forceLrInDebug: Boolean = false,
    val preferGpu: Boolean = false,
    val gpuBlockedMessage: String? = null,
    val turnConfirmationMode: TurnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER,
    val persistedEngineState: PersistedEngineState? = null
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
        val voiceLanguage = VoiceLanguage.entries.firstOrNull {
            it.name == prefs[KEY_VOICE_LANGUAGE]
        } ?: VoiceLanguage.ENGLISH
        val modelChoice = prefs[KEY_POSTURE_MODEL]?.let { raw ->
            PostureModelChoice.entries.firstOrNull { it.name == raw }
        }
        val forceLrDebug = prefs[KEY_FORCE_LR_DEBUG] ?: false
        val preferGpu = prefs[KEY_PREFER_GPU] ?: false
        val gpuBlockedMessage = prefs[KEY_GPU_BLOCKED_MSG]
        val turnConfirmationMode = TurnConfirmationMode.entries.firstOrNull {
            it.name == prefs[KEY_TURN_CONFIRMATION_MODE]
        } ?: TurnConfirmationMode.ASK_CAREGIVER

        val persistedState = decodePersistedEngineState(prefs)

        AppPreferences(
            consentAcceptedAtMs = consentAt,
            carePlan = plan,
            rotationOrder = order,
            hasCalibrated = prefs[KEY_HAS_CALIBRATED] ?: false,
            sourceMode = sourceMode,
            voiceLanguage = voiceLanguage,
            postureModelChoice = modelChoice,
            forceLrInDebug = forceLrDebug,
            preferGpu = preferGpu && gpuBlockedMessage == null,
            gpuBlockedMessage = gpuBlockedMessage,
            turnConfirmationMode = turnConfirmationMode,
            persistedEngineState = persistedState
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

    suspend fun setVoiceLanguage(language: VoiceLanguage) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_VOICE_LANGUAGE] = language.name
        }
    }

    suspend fun setPostureModelChoice(choice: PostureModelChoice) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_POSTURE_MODEL] = choice.name
        }
    }

    suspend fun setForceLrInDebug(force: Boolean) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_FORCE_LR_DEBUG] = force
        }
    }

    suspend fun setPreferGpu(preferGpu: Boolean) {
        context.appPreferencesDataStore.edit { prefs ->
            // Never auto-enable GPU if a previous GPU initialization/runtime failure occurred.
            val blocked = prefs[KEY_GPU_BLOCKED_MSG] != null
            prefs[KEY_PREFER_GPU] = preferGpu && !blocked
        }
    }

    suspend fun recordGpuFailure(reason: String) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_PREFER_GPU] = false
            prefs[KEY_GPU_BLOCKED_MSG] = reason
        }
    }

    suspend fun setTurnConfirmationMode(mode: TurnConfirmationMode) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_TURN_CONFIRMATION_MODE] = mode.name
        }
    }

    suspend fun saveEngineState(state: PersistedEngineState?) {
        context.appPreferencesDataStore.edit { prefs ->
            if (state == null) {
                prefs.remove(KEY_ENGINE_TYPE)
                prefs.remove(KEY_ENGINE_POSTURE)
                prefs.remove(KEY_ENGINE_LAST_CONFIRMED_AT)
                prefs.remove(KEY_ENGINE_ALERT_LEVEL)
                prefs.remove(KEY_ENGINE_SNOOZED_UNTIL)
                prefs.remove(KEY_ENGINE_DEMO_MODE)
            } else {
                prefs[KEY_ENGINE_TYPE] = state.type.name
                prefs[KEY_ENGINE_POSTURE] = state.currentPosture.name
                prefs[KEY_ENGINE_LAST_CONFIRMED_AT] = state.lastConfirmedAt
                prefs[KEY_ENGINE_ALERT_LEVEL] = state.alertLevel
                if (state.snoozedUntil != null) {
                    prefs[KEY_ENGINE_SNOOZED_UNTIL] = state.snoozedUntil
                } else {
                    prefs.remove(KEY_ENGINE_SNOOZED_UNTIL)
                }
                prefs[KEY_ENGINE_DEMO_MODE] = state.demoMode
            }
        }
    }

    private fun decodePersistedEngineState(prefs: Preferences): PersistedEngineState? {
        val typeName = prefs[KEY_ENGINE_TYPE] ?: return null
        val postureName = prefs[KEY_ENGINE_POSTURE] ?: return null
        val lastConfirmedAt = prefs[KEY_ENGINE_LAST_CONFIRMED_AT] ?: return null
        val type = CareStateType.entries.firstOrNull { it.name == typeName } ?: return null
        val posture = Posture.entries.firstOrNull { it.name == postureName } ?: return null
        if (!posture.isValid) return null
        return PersistedEngineState(
            type = type,
            currentPosture = posture,
            lastConfirmedAt = lastConfirmedAt,
            alertLevel = (prefs[KEY_ENGINE_ALERT_LEVEL] ?: 0).coerceIn(0, 3),
            snoozedUntil = prefs[KEY_ENGINE_SNOOZED_UNTIL],
            demoMode = prefs[KEY_ENGINE_DEMO_MODE] ?: false
        )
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
        private val KEY_VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        private val KEY_POSTURE_MODEL = stringPreferencesKey("posture_model")
        private val KEY_FORCE_LR_DEBUG = booleanPreferencesKey("force_lr_debug")
        private val KEY_PREFER_GPU = booleanPreferencesKey("prefer_gpu")
        private val KEY_GPU_BLOCKED_MSG = stringPreferencesKey("gpu_blocked_msg")
        private val KEY_TURN_CONFIRMATION_MODE = stringPreferencesKey("turn_confirmation_mode")
        private val KEY_ENGINE_TYPE = stringPreferencesKey("engine_type")
        private val KEY_ENGINE_POSTURE = stringPreferencesKey("engine_posture")
        private val KEY_ENGINE_LAST_CONFIRMED_AT = longPreferencesKey("engine_last_confirmed_at")
        private val KEY_ENGINE_ALERT_LEVEL = intPreferencesKey("engine_alert_level")
        private val KEY_ENGINE_SNOOZED_UNTIL = longPreferencesKey("engine_snoozed_until")
        private val KEY_ENGINE_DEMO_MODE = booleanPreferencesKey("engine_demo_mode")
    }
}
