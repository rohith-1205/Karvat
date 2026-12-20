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

/** Snapshot of onboarding, active patient profile, care plan, voice, and monitoring preferences. */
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
    val muteNonCriticalProblemVoice: Boolean = false,
    val hasSeenKeepRunningGuide: Boolean = false,
    val hasCompletedGuide: Boolean = false,
    val appLanguageTag: String = "en",
    val hasChosenLanguage: Boolean = false,
    val persistedEngineState: PersistedEngineState? = null,
    val profiles: List<PatientProfile> = emptyList(),
    val activePatientId: String? = null
) {
    val activeProfile: PatientProfile?
        get() = profiles.firstOrNull { it.id == activePatientId } ?: profiles.firstOrNull()

    val hasConsent: Boolean
        get() = (activeProfile?.consentAt ?: consentAcceptedAtMs) != null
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
        val storedProfiles = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES])
        val storedActiveId = prefs[KEY_ACTIVE_PATIENT_ID]
        val (profiles, activeId) = resolveProfilesAndActive(
            storedProfiles = storedProfiles,
            storedActiveId = storedActiveId,
            legacyConsentAtMs = consentAt,
            legacyPlan = plan
        )
        val activeProfile = profiles.firstOrNull { it.id == activeId }

        val effectivePlan = if (activeId != null) {
            decodePlanForPatient(prefs, activeId) ?: plan
        } else {
            plan
        }
        val effectiveOrder = if (activeId != null) {
            decodeRotationOrder(prefs[rotationKey(activeId)]) .ifEmpty { order }
        } else {
            order
        }
        val effectiveEngineState = if (activeId != null) {
            decodePersistedEngineStateForPatient(prefs, activeId) ?: if (activeId == LEGACY_PATIENT_ID) persistedState else null
        } else {
            persistedState
        }

        AppPreferences(
            consentAcceptedAtMs = activeProfile?.consentAt ?: consentAt,
            carePlan = effectivePlan,
            rotationOrder = effectiveOrder,
            hasCalibrated = prefs[KEY_HAS_CALIBRATED] ?: false,
            sourceMode = sourceMode,
            voiceLanguage = voiceLanguage,
            postureModelChoice = modelChoice,
            forceLrInDebug = forceLrDebug,
            preferGpu = preferGpu && gpuBlockedMessage == null,
            gpuBlockedMessage = gpuBlockedMessage,
            turnConfirmationMode = turnConfirmationMode,
            muteNonCriticalProblemVoice = prefs[KEY_MUTE_NON_CRITICAL_PROBLEM_VOICE] ?: false,
            hasSeenKeepRunningGuide = prefs[KEY_SEEN_KEEP_RUNNING_GUIDE] ?: false,
            hasCompletedGuide = prefs[KEY_COMPLETED_GUIDE] ?: false,
            appLanguageTag = prefs[KEY_APP_LANGUAGE_TAG] ?: "en",
            hasChosenLanguage = prefs[KEY_HAS_CHOSEN_LANGUAGE] ?: false,
            persistedEngineState = effectiveEngineState,
            profiles = profiles,
            activePatientId = activeId
        )
    }

    suspend fun saveConsentAccepted(timestampMs: Long) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_CONSENT_AT_MS] = timestampMs
            val currentProfiles = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES]).toMutableList()
            val activeId = prefs[KEY_ACTIVE_PATIENT_ID] ?: LEGACY_PATIENT_ID
            val idx = currentProfiles.indexOfFirst { it.id == activeId }
            if (idx >= 0) {
                currentProfiles[idx] = currentProfiles[idx].copy(consentAt = timestampMs)
            } else {
                val alias = prefs[KEY_PATIENT_ALIAS]?.takeIf { it.isNotBlank() } ?: "Patient"
                currentProfiles.add(
                    PatientProfile(
                        id = activeId,
                        alias = alias,
                        createdAt = timestampMs,
                        consentAt = timestampMs
                    )
                )
            }
            prefs[KEY_PATIENT_PROFILES] = PatientProfileCodec.encode(currentProfiles)
            prefs[KEY_ACTIVE_PATIENT_ID] = activeId
        }
    }

    suspend fun saveCarePlan(plan: CarePlan, rotationOrder: List<Posture>) {
        context.appPreferencesDataStore.edit { prefs ->
            val trimmedAlias = plan.patientAlias.trim()
            val normalizedPlan = plan.copy(patientAlias = trimmedAlias)
            val consentAt = prefs[KEY_CONSENT_AT_MS] ?: System.currentTimeMillis()
            val currentProfiles = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES]).toMutableList()
            val activeId = prefs[KEY_ACTIVE_PATIENT_ID] ?: LEGACY_PATIENT_ID
            val idx = currentProfiles.indexOfFirst { it.id == activeId }
            if (idx >= 0) {
                currentProfiles[idx] = currentProfiles[idx].copy(alias = trimmedAlias)
            } else {
                currentProfiles.add(
                    PatientProfile(
                        id = activeId,
                        alias = trimmedAlias,
                        createdAt = consentAt,
                        consentAt = prefs[KEY_CONSENT_AT_MS]
                    )
                )
            }
            prefs[KEY_PATIENT_PROFILES] = PatientProfileCodec.encode(currentProfiles)
            prefs[KEY_ACTIVE_PATIENT_ID] = activeId

            // Keep legacy keys mirrored for backwards compatibility with active profile.
            prefs[KEY_PATIENT_ALIAS] = trimmedAlias
            prefs[KEY_INTERVAL_MIN] = normalizedPlan.intervalMin
            prefs[KEY_GRACE_MIN] = normalizedPlan.graceMin
            prefs[KEY_DEMO_MODE] = normalizedPlan.demoMode
            prefs[KEY_ROTATION_ORDER] = encodeRotationOrder(rotationOrder)

            writePlanForPatient(prefs, activeId, normalizedPlan, rotationOrder)
        }
    }

    suspend fun setDemoMode(enabled: Boolean) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_DEMO_MODE] = enabled
            val activeId = prefs[KEY_ACTIVE_PATIENT_ID]
            if (activeId != null) {
                prefs[demoKey(activeId)] = enabled
            }
        }
    }

    suspend fun updateCaregiverName(name: String?) {
        context.appPreferencesDataStore.edit { prefs ->
            val activeId = prefs[KEY_ACTIVE_PATIENT_ID] ?: return@edit
            val currentProfiles = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES]).toMutableList()
            val idx = currentProfiles.indexOfFirst { it.id == activeId }
            if (idx >= 0) {
                currentProfiles[idx] = currentProfiles[idx].copy(
                    caregiverName = name?.trim()?.takeIf { it.isNotBlank() }
                )
                prefs[KEY_PATIENT_PROFILES] = PatientProfileCodec.encode(currentProfiles)
            }
        }
    }

    /** Creates a brand-new patient profile, saves its plan/consent, and activates it immediately. */
    suspend fun createAndSwitchToNewPatient(
        alias: String,
        consentAtMs: Long,
        plan: CarePlan,
        rotationOrder: List<Posture>,
        caregiverName: String? = null
    ): PatientProfile {
        val trimmedAlias = alias.trim()
        val profile = PatientProfile(
            alias = trimmedAlias,
            createdAt = consentAtMs,
            consentAt = consentAtMs,
            caregiverName = caregiverName?.trim()?.takeIf { it.isNotBlank() }
        )
        context.appPreferencesDataStore.edit { prefs ->
            val currentProfiles = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES]).toMutableList()
            currentProfiles.add(profile)
            prefs[KEY_PATIENT_PROFILES] = PatientProfileCodec.encode(currentProfiles)
            prefs[KEY_ACTIVE_PATIENT_ID] = profile.id
            prefs[KEY_CONSENT_AT_MS] = consentAtMs

            val normalizedPlan = plan.copy(patientAlias = trimmedAlias)
            prefs[KEY_PATIENT_ALIAS] = trimmedAlias
            prefs[KEY_INTERVAL_MIN] = normalizedPlan.intervalMin
            prefs[KEY_GRACE_MIN] = normalizedPlan.graceMin
            prefs[KEY_DEMO_MODE] = normalizedPlan.demoMode
            prefs[KEY_ROTATION_ORDER] = encodeRotationOrder(rotationOrder)

            writePlanForPatient(prefs, profile.id, normalizedPlan, rotationOrder)
            clearEngineStateForPatient(prefs, profile.id)
        }
        return profile
    }

    /** Switches the active patient to an existing profile ID without touching other profiles' data. */
    suspend fun switchToPatient(patientId: String) {
        context.appPreferencesDataStore.edit { prefs ->
            val currentProfiles = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES])
            val target = currentProfiles.firstOrNull { it.id == patientId } ?: return@edit
            prefs[KEY_ACTIVE_PATIENT_ID] = target.id
            target.consentAt?.let { prefs[KEY_CONSENT_AT_MS] = it }
            val targetPlan = decodePlanForPatient(prefs, target.id)
            if (targetPlan != null) {
                prefs[KEY_PATIENT_ALIAS] = targetPlan.patientAlias
                prefs[KEY_INTERVAL_MIN] = targetPlan.intervalMin
                prefs[KEY_GRACE_MIN] = targetPlan.graceMin
                prefs[KEY_DEMO_MODE] = targetPlan.demoMode
            }
            prefs[KEY_ROTATION_ORDER] = prefs[rotationKey(target.id)].orEmpty()
        }
    }

    /** Deletes a profile's stored plan & engine state; if active, switches to another remaining profile. */
    suspend fun deletePatientProfile(patientId: String) {
        context.appPreferencesDataStore.edit { prefs ->
            val remaining = PatientProfileCodec.decode(prefs[KEY_PATIENT_PROFILES])
                .filterNot { it.id == patientId }
            prefs[KEY_PATIENT_PROFILES] = PatientProfileCodec.encode(remaining)
            prefs.remove(aliasKey(patientId))
            prefs.remove(intervalKey(patientId))
            prefs.remove(graceKey(patientId))
            prefs.remove(demoKey(patientId))
            prefs.remove(rotationKey(patientId))
            clearEngineStateForPatient(prefs, patientId)

            val activeId = prefs[KEY_ACTIVE_PATIENT_ID]
            if (activeId == patientId) {
                val fallback = remaining.firstOrNull()
                if (fallback != null) {
                    prefs[KEY_ACTIVE_PATIENT_ID] = fallback.id
                    fallback.consentAt?.let { prefs[KEY_CONSENT_AT_MS] = it }
                    val fbPlan = decodePlanForPatient(prefs, fallback.id)
                    if (fbPlan != null) {
                        prefs[KEY_PATIENT_ALIAS] = fbPlan.patientAlias
                        prefs[KEY_INTERVAL_MIN] = fbPlan.intervalMin
                        prefs[KEY_GRACE_MIN] = fbPlan.graceMin
                        prefs[KEY_DEMO_MODE] = fbPlan.demoMode
                    }
                } else {
                    prefs.remove(KEY_ACTIVE_PATIENT_ID)
                    prefs.remove(KEY_PATIENT_ALIAS)
                    prefs.remove(KEY_INTERVAL_MIN)
                    prefs.remove(KEY_GRACE_MIN)
                    prefs.remove(KEY_DEMO_MODE)
                    prefs.remove(KEY_CONSENT_AT_MS)
                }
            }
        }
    }

    suspend fun saveEngineStateForPatient(patientId: String, state: PersistedEngineState?) {
        context.appPreferencesDataStore.edit { prefs ->
            writeEngineStateForPatient(prefs, patientId, state)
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

    suspend fun setMuteNonCriticalProblemVoice(muted: Boolean) {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_MUTE_NON_CRITICAL_PROBLEM_VOICE] = muted
        }
    }

    suspend fun markKeepRunningGuideSeen() {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_SEEN_KEEP_RUNNING_GUIDE] = true
        }
    }

    suspend fun markGuideCompleted() {
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_COMPLETED_GUIDE] = true
        }
    }

    suspend fun setAppLanguageTag(tag: String) {
        val normalized = when (tag) {
            "ta", "hi" -> tag
            else -> "en"
        }
        context.appPreferencesDataStore.edit { prefs ->
            prefs[KEY_APP_LANGUAGE_TAG] = normalized
            prefs[KEY_HAS_CHOSEN_LANGUAGE] = true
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

    private fun writePlanForPatient(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        patientId: String,
        plan: CarePlan,
        rotationOrder: List<Posture>
    ) {
        prefs[aliasKey(patientId)] = plan.patientAlias
        prefs[intervalKey(patientId)] = plan.intervalMin
        prefs[graceKey(patientId)] = plan.graceMin
        prefs[demoKey(patientId)] = plan.demoMode
        prefs[rotationKey(patientId)] = encodeRotationOrder(rotationOrder)
    }

    private fun decodePlanForPatient(prefs: Preferences, patientId: String): CarePlan? {
        val alias = prefs[aliasKey(patientId)] ?: return null
        val interval = prefs[intervalKey(patientId)] ?: return null
        if (alias.isBlank() || interval <= 0) return null
        return CarePlan(
            patientAlias = alias,
            intervalMin = interval,
            graceMin = (prefs[graceKey(patientId)] ?: DEFAULT_GRACE_MIN).coerceAtLeast(0),
            demoMode = prefs[demoKey(patientId)] ?: false
        )
    }

    private fun writeEngineStateForPatient(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        patientId: String,
        state: PersistedEngineState?
    ) {
        if (state == null) {
            clearEngineStateForPatient(prefs, patientId)
        } else {
            prefs[engineTypeKey(patientId)] = state.type.name
            prefs[enginePostureKey(patientId)] = state.currentPosture.name
            prefs[engineLastConfirmedKey(patientId)] = state.lastConfirmedAt
            prefs[engineAlertLevelKey(patientId)] = state.alertLevel
            if (state.snoozedUntil != null) {
                prefs[engineSnoozedKey(patientId)] = state.snoozedUntil
            } else {
                prefs.remove(engineSnoozedKey(patientId))
            }
            prefs[engineDemoKey(patientId)] = state.demoMode
            prefs[engineSnoozeCountKey(patientId)] = state.snoozeCount
            prefs[engineSnoozeTotalKey(patientId)] = state.snoozeTotalMs
        }
    }

    private fun clearEngineStateForPatient(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        patientId: String
    ) {
        prefs.remove(engineTypeKey(patientId))
        prefs.remove(enginePostureKey(patientId))
        prefs.remove(engineLastConfirmedKey(patientId))
        prefs.remove(engineAlertLevelKey(patientId))
        prefs.remove(engineSnoozedKey(patientId))
        prefs.remove(engineDemoKey(patientId))
        prefs.remove(engineSnoozeCountKey(patientId))
        prefs.remove(engineSnoozeTotalKey(patientId))
    }

    private fun decodePersistedEngineStateForPatient(
        prefs: Preferences,
        patientId: String
    ): PersistedEngineState? {
        val typeName = prefs[engineTypeKey(patientId)] ?: return null
        val postureName = prefs[enginePostureKey(patientId)] ?: return null
        val lastConfirmedAt = prefs[engineLastConfirmedKey(patientId)] ?: return null
        val type = CareStateType.entries.firstOrNull { it.name == typeName } ?: return null
        val posture = Posture.entries.firstOrNull { it.name == postureName } ?: return null
        if (!posture.isValid) return null
        return PersistedEngineState(
            type = type,
            currentPosture = posture,
            lastConfirmedAt = lastConfirmedAt,
            alertLevel = (prefs[engineAlertLevelKey(patientId)] ?: 0).coerceIn(0, 3),
            snoozedUntil = prefs[engineSnoozedKey(patientId)],
            demoMode = prefs[engineDemoKey(patientId)] ?: false,
            snoozeCount = prefs[engineSnoozeCountKey(patientId)] ?: 0,
            snoozeTotalMs = prefs[engineSnoozeTotalKey(patientId)] ?: 0L
        )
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
        private val KEY_MUTE_NON_CRITICAL_PROBLEM_VOICE = booleanPreferencesKey("mute_non_critical_problem_voice")
        private val KEY_SEEN_KEEP_RUNNING_GUIDE = booleanPreferencesKey("has_seen_keep_running_guide")
        private val KEY_COMPLETED_GUIDE = booleanPreferencesKey("has_completed_guide")
        private val KEY_APP_LANGUAGE_TAG = stringPreferencesKey("app_language_tag")
        private val KEY_HAS_CHOSEN_LANGUAGE = booleanPreferencesKey("has_chosen_language")
        private val KEY_ENGINE_TYPE = stringPreferencesKey("engine_type")
        private val KEY_ENGINE_POSTURE = stringPreferencesKey("engine_posture")
        private val KEY_ENGINE_LAST_CONFIRMED_AT = longPreferencesKey("engine_last_confirmed_at")
        private val KEY_ENGINE_ALERT_LEVEL = intPreferencesKey("engine_alert_level")
        private val KEY_ENGINE_SNOOZED_UNTIL = longPreferencesKey("engine_snoozed_until")
        private val KEY_ENGINE_DEMO_MODE = booleanPreferencesKey("engine_demo_mode")
        private val KEY_PATIENT_PROFILES = stringPreferencesKey("patient_profiles")
        private val KEY_ACTIVE_PATIENT_ID = stringPreferencesKey("active_patient_id")

        private fun aliasKey(id: String) = stringPreferencesKey("p_${id}_alias")
        private fun intervalKey(id: String) = intPreferencesKey("p_${id}_interval")
        private fun graceKey(id: String) = intPreferencesKey("p_${id}_grace")
        private fun demoKey(id: String) = booleanPreferencesKey("p_${id}_demo")
        private fun rotationKey(id: String) = stringPreferencesKey("p_${id}_rotation")
        private fun engineTypeKey(id: String) = stringPreferencesKey("p_${id}_eng_type")
        private fun enginePostureKey(id: String) = stringPreferencesKey("p_${id}_eng_posture")
        private fun engineLastConfirmedKey(id: String) = longPreferencesKey("p_${id}_eng_last")
        private fun engineAlertLevelKey(id: String) = intPreferencesKey("p_${id}_eng_alert")
        private fun engineSnoozedKey(id: String) = longPreferencesKey("p_${id}_eng_snooze")
        private fun engineDemoKey(id: String) = booleanPreferencesKey("p_${id}_eng_demo")
        private fun engineSnoozeCountKey(id: String) = intPreferencesKey("p_${id}_eng_snooze_cnt")
        private fun engineSnoozeTotalKey(id: String) = longPreferencesKey("p_${id}_eng_snooze_ms")

        /**
         * Pure helper migrating legacy single-patient installs to a single [PatientProfile]
         * using [LEGACY_PATIENT_ID] so existing Room rows remain attached with zero data loss.
         */
        fun resolveProfilesAndActive(
            storedProfiles: List<PatientProfile>,
            storedActiveId: String?,
            legacyConsentAtMs: Long?,
            legacyPlan: CarePlan?
        ): Pair<List<PatientProfile>, String?> {
            if (storedProfiles.isNotEmpty()) {
                val active = storedProfiles.firstOrNull { it.id == storedActiveId }?.id
                    ?: storedProfiles.first().id
                return storedProfiles to active
            }
            if (legacyPlan != null || legacyConsentAtMs != null) {
                val migrated = PatientProfile(
                    id = LEGACY_PATIENT_ID,
                    alias = legacyPlan?.patientAlias?.takeIf { it.isNotBlank() } ?: "Patient",
                    createdAt = legacyConsentAtMs ?: 0L,
                    consentAt = legacyConsentAtMs
                )
                return listOf(migrated) to migrated.id
            }
            return emptyList<PatientProfile>() to null
        }
    }
}
