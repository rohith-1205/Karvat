package karvat.app.platform

import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.util.Log
import karvat.app.R
import karvat.core.care.CareEvent
import karvat.core.care.Evidence
import karvat.core.model.Posture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** Supported voice prompt languages selectable in Settings. */
enum class VoiceLanguage(val label: String, val locale: Locale) {
    ENGLISH("English", Locale("en", "IN")),
    TAMIL("Tamil", Locale("ta", "IN")),
    HINDI("Hindi", Locale("hi", "IN"))
}

/** Availability of installed strictly-offline on-device TTS voices. */
data class VoiceAvailability(
    val english: Boolean = false,
    val tamil: Boolean = false,
    val hindi: Boolean = false,
    val initialized: Boolean = false,
    val activeVoiceName: String? = null,
    val activeVoiceOffline: Boolean = false
) {
    fun isAvailable(language: VoiceLanguage): Boolean = when (language) {
        VoiceLanguage.ENGLISH -> english
        VoiceLanguage.TAMIL -> tamil
        VoiceLanguage.HINDI -> hindi
    }

    val anyOfflineAvailable: Boolean
        get() = english || tamil || hindi

    fun statusBanner(selectedLanguage: VoiceLanguage): String? {
        if (!initialized) return null
        if (!anyOfflineAvailable || !english && !isAvailable(selectedLanguage)) {
            return "Voice unavailable on this phone"
        }
        if (selectedLanguage != VoiceLanguage.ENGLISH && !isAvailable(selectedLanguage)) {
            return "${selectedLanguage.label} voice not installed — speaking English"
        }
        return null
    }
}

/**
 * Strictly-offline Android TextToSpeech wrapper for turning prompts, confirmations, and alerts.
 *
 * WHY: Karvat has no INTERNET permission, but the TTS engine is a separate app, and reminder text
 * contains the patient alias. Therefore we only ever select offline installed voices and never
 * fall back to a network voice.
 */
class Speaker(context: Context) {

    private val appContext = context.applicationContext
    private val utteranceCounter = AtomicLong(0L)

    private val _availability = MutableStateFlow(VoiceAvailability())
    val availability: StateFlow<VoiceAvailability> = _availability.asStateFlow()

    @Volatile
    private var selectedLanguage: VoiceLanguage = VoiceLanguage.ENGLISH

    @Volatile
    private var offlineVoicesByLang: Map<VoiceLanguage, Voice> = emptyMap()

    @Volatile
    private var lastLoggedKey: String? = null

    private var tts: TextToSpeech? = null
    private var isReady = false

    init {
        tts = TextToSpeech(appContext) { status ->
            val engine = tts
            if (status == TextToSpeech.SUCCESS && engine != null) {
                isReady = true
                refreshOfflineVoices(engine)
            } else {
                isReady = false
                offlineVoicesByLang = emptyMap()
                _availability.value = VoiceAvailability(initialized = true)
                Log.w(TAG, "TTS init failed (status=$status); voice unavailable.")
            }
        }
    }

    fun setLanguage(language: VoiceLanguage) {
        selectedLanguage = language
        updateActiveVoiceMetadata()
    }

    /** Logs the selected voice name and offline status once per session. */
    fun logSessionVoice(sessionId: String) {
        val avail = _availability.value
        if (!avail.initialized) {
            lastLoggedKey = null
            return
        }
        val key = "$sessionId:${selectedLanguage.name}:${avail.activeVoiceName}"
        if (lastLoggedKey == key) return
        lastLoggedKey = key
        Log.i(
            TAG,
            "TTS session=$sessionId language=${selectedLanguage.label} " +
                "voice=${avail.activeVoiceName ?: "none"} offline=${avail.activeVoiceOffline}"
        )
    }

    /** Speaks a short offline test sentence in the active offline voice. */
    fun speakTestSample() {
        val (voice, resContext) = resolveOfflineVoiceAndContext()
        if (voice == null) return
        val text = resContext.getString(R.string.tts_test_sample)
        speak(text = text, voice = voice, useAlarmStream = false)
    }

    /** Speaks a standalone alert/notice phrase using the active offline voice. */
    fun speakNotice(message: String, useAlarmStream: Boolean = false) {
        val (voice, _) = resolveOfflineVoiceAndContext()
        if (voice == null) return
        speak(text = message, voice = voice, useAlarmStream = useAlarmStream)
    }

    /** Speaks the appropriate localized prompt for [event] if an offline voice exists. */
    fun speakCareEvent(
        event: CareEvent,
        patientAlias: String,
        nextSuggestedSide: Posture?,
        nextDueAtMs: Long,
        formatTime: (Long) -> String
    ) {
        val (voice, resContext) = resolveOfflineVoiceAndContext()
        if (voice == null) return

        when (event) {
            is CareEvent.AlertFired -> {
                val sideText = sideWord(resContext, nextSuggestedSide)
                val text = resContext.getString(R.string.tts_due, patientAlias, sideText)
                speak(text = text, voice = voice, useAlarmStream = event.level >= 3)
            }

            is CareEvent.ChangeDetected -> {
                val sideText = sideWord(resContext, event.to)
                val text = resContext.getString(R.string.tts_turn_detected, sideText)
                speak(text = text, voice = voice, useAlarmStream = false)
            }

            is CareEvent.TurnRecorded -> {
                if (event.evidence == Evidence.VERIFIED || event.evidence == Evidence.CAREGIVER_ONLY) {
                    val text = resContext.getString(R.string.tts_recorded, formatTime(nextDueAtMs))
                    speak(text = text, voice = voice, useAlarmStream = false)
                }
            }

            is CareEvent.ViewLost -> {
                val reason = event.reason
                val text = when {
                    reason == "Camera off: app not visible" ->
                        "Camera paused. Keep Karvat open to keep watching."
                    reason.isNullOrBlank() ->
                        resContext.getString(R.string.tts_unclear, patientAlias)
                    else -> reason
                }
                speak(text = text, voice = voice, useAlarmStream = false)
            }

            is CareEvent.Snoozed -> {
                val text = if (event.durationMs < 60_000L) {
                    val secs = (event.durationMs / 1_000L).toInt().coerceAtLeast(1)
                    resContext.getString(R.string.tts_snoozed_seconds, secs)
                } else {
                    resContext.getString(R.string.tts_snoozed, event.min)
                }
                speak(text = text, voice = voice, useAlarmStream = false)
            }

            is CareEvent.ViewRestored,
            is CareEvent.Paused,
            is CareEvent.Resumed,
            is CareEvent.TurnSeen,
            is CareEvent.TurnCancelled -> Unit
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (_: Throwable) {
        }
    }

    fun release() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        } finally {
            tts = null
            isReady = false
            offlineVoicesByLang = emptyMap()
        }
    }

    private fun refreshOfflineVoices(engine: TextToSpeech) {
        val androidVoices = try {
            engine.voices.orEmpty().toList()
        } catch (_: Throwable) {
            emptyList()
        }

        val byName = androidVoices.associateBy { it.name }
        val candidates = androidVoices.map { voice ->
            VoiceCandidate(
                name = voice.name,
                localeLanguage = voice.locale?.language.orEmpty(),
                localeCountry = voice.locale?.country.orEmpty(),
                networkConnectionRequired = voice.isNetworkConnectionRequired,
                notInstalled = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true,
                embeddedSynthesis = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS) == true
            )
        }

        val resolved = LinkedHashMap<VoiceLanguage, Voice>()
        for (lang in VoiceLanguage.entries) {
            val match = selectOfflineVoice(candidates, lang.locale)
            val androidVoice = match?.let { byName[it.name] }
            if (androidVoice != null) {
                resolved[lang] = androidVoice
            }
        }
        offlineVoicesByLang = resolved
        updateActiveVoiceMetadata()
    }

    private fun updateActiveVoiceMetadata() {
        if (!isReady) return
        val resolved = offlineVoicesByLang
        val activeVoice = resolveActiveOfflineVoice(resolved)
        _availability.value = VoiceAvailability(
            english = resolved.containsKey(VoiceLanguage.ENGLISH),
            tamil = resolved.containsKey(VoiceLanguage.TAMIL),
            hindi = resolved.containsKey(VoiceLanguage.HINDI),
            initialized = true,
            activeVoiceName = activeVoice?.name,
            activeVoiceOffline = activeVoice != null
        )
    }

    private fun resolveActiveOfflineVoice(resolved: Map<VoiceLanguage, Voice>): Voice? =
        resolved[selectedLanguage] ?: resolved[VoiceLanguage.ENGLISH]

    private fun resolveOfflineVoiceAndContext(): Pair<Voice?, Context> {
        val resolved = offlineVoicesByLang
        val chosenLang = when {
            resolved.containsKey(selectedLanguage) -> selectedLanguage
            resolved.containsKey(VoiceLanguage.ENGLISH) -> VoiceLanguage.ENGLISH
            else -> return null to appContext
        }
        val voice = resolved[chosenLang] ?: return null to appContext
        val resLocale = if (chosenLang == VoiceLanguage.ENGLISH) Locale.ENGLISH else chosenLang.locale
        val config = Configuration(appContext.resources.configuration).apply {
            setLocale(resLocale)
        }
        return voice to appContext.createConfigurationContext(config)
    }

    private fun speak(text: String, voice: Voice, useAlarmStream: Boolean) {
        val engine = tts ?: return
        if (!isReady) return
        // WHY: Double-check offline flag so a network voice can never slip through.
        if (voice.isNetworkConnectionRequired) return
        try {
            engine.voice = voice
            val attrs = AudioAttributes.Builder()
                .setUsage(
                    if (useAlarmStream) {
                        AudioAttributes.USAGE_ALARM
                    } else {
                        AudioAttributes.USAGE_NOTIFICATION_EVENT
                    }
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            engine.setAudioAttributes(attrs)
            engine.speak(
                text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "karvat_${utteranceCounter.incrementAndGet()}"
            )
        } catch (_: Throwable) {
        }
    }

    private fun sideWord(resContext: Context, posture: Posture?): String = when (posture) {
        Posture.LEFT_SIDE -> resContext.getString(R.string.tts_side_left)
        Posture.RIGHT_SIDE -> resContext.getString(R.string.tts_side_right)
        Posture.SUPINE -> resContext.getString(R.string.tts_side_back)
        else -> resContext.getString(R.string.tts_side_other)
    }

    private companion object {
        const val TAG = "KarvatSpeaker"
    }
}
