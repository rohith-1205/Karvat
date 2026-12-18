package karvat.app.platform

import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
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

/** Availability of installed on-device TTS voices reported at startup. */
data class VoiceAvailability(
    val english: Boolean = false,
    val tamil: Boolean = false,
    val hindi: Boolean = false,
    val initialized: Boolean = false
) {
    fun isAvailable(language: VoiceLanguage): Boolean = when (language) {
        VoiceLanguage.ENGLISH -> english
        VoiceLanguage.TAMIL -> tamil
        VoiceLanguage.HINDI -> hindi
    }
}

/**
 * Offline Android TextToSpeech wrapper for turning prompts, confirmations, and alerts.
 * Falls back to English when a requested regional voice is not installed, uses ALARM audio
 * attributes for alert level 3, and flushes stale queued utterances.
 */
class Speaker(context: Context) {

    private val appContext = context.applicationContext
    private val utteranceCounter = AtomicLong(0L)

    private val _availability = MutableStateFlow(VoiceAvailability())
    val availability: StateFlow<VoiceAvailability> = _availability.asStateFlow()

    @Volatile
    private var selectedLanguage: VoiceLanguage = VoiceLanguage.ENGLISH

    @Volatile
    private var englishLocale: Locale = Locale.ENGLISH

    private var tts: TextToSpeech? = null
    private var isReady = false

    init {
        tts = TextToSpeech(appContext) { status ->
            val engine = tts
            if (status == TextToSpeech.SUCCESS && engine != null) {
                isReady = true
                val enInAvailable = isLocaleAvailable(engine, Locale("en", "IN"))
                val enFallbackAvailable = isLocaleAvailable(engine, Locale.ENGLISH)
                englishLocale = if (enInAvailable) Locale("en", "IN") else Locale.ENGLISH

                _availability.value = VoiceAvailability(
                    english = enInAvailable || enFallbackAvailable,
                    tamil = isLocaleAvailable(engine, VoiceLanguage.TAMIL.locale),
                    hindi = isLocaleAvailable(engine, VoiceLanguage.HINDI.locale),
                    initialized = true
                )
            } else {
                isReady = false
                _availability.value = VoiceAvailability(initialized = true)
            }
        }
    }

    fun setLanguage(language: VoiceLanguage) {
        selectedLanguage = language
    }

    /** Speaks the appropriate localized prompt for [event]. */
    fun speakCareEvent(
        event: CareEvent,
        patientAlias: String,
        nextSuggestedSide: Posture?,
        nextDueAtMs: Long,
        formatTime: (Long) -> String
    ) {
        val (ttsLocale, resContext) = resolveLocaleAndContext()
        when (event) {
            is CareEvent.AlertFired -> {
                val sideText = sideWord(resContext, nextSuggestedSide)
                val text = resContext.getString(R.string.tts_due, patientAlias, sideText)
                speak(text = text, locale = ttsLocale, useAlarmStream = event.level >= 3)
            }

            is CareEvent.ChangeDetected -> {
                val sideText = sideWord(resContext, event.to)
                val text = resContext.getString(R.string.tts_confirm, patientAlias, sideText)
                speak(text = text, locale = ttsLocale, useAlarmStream = false)
            }

            is CareEvent.TurnRecorded -> {
                if (event.evidence == Evidence.VERIFIED || event.evidence == Evidence.CAREGIVER_ONLY) {
                    val text = resContext.getString(R.string.tts_recorded, formatTime(nextDueAtMs))
                    speak(text = text, locale = ttsLocale, useAlarmStream = false)
                }
            }

            is CareEvent.ViewLost -> {
                val text = resContext.getString(R.string.tts_unclear, patientAlias)
                speak(text = text, locale = ttsLocale, useAlarmStream = false)
            }

            is CareEvent.Snoozed -> {
                val text = resContext.getString(R.string.tts_snoozed, event.min)
                speak(text = text, locale = ttsLocale, useAlarmStream = false)
            }

            is CareEvent.ViewRestored,
            is CareEvent.Paused,
            is CareEvent.Resumed -> Unit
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
        }
    }

    private fun speak(text: String, locale: Locale, useAlarmStream: Boolean) {
        val engine = tts ?: return
        if (!isReady) return
        try {
            engine.language = locale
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

    private fun resolveLocaleAndContext(): Pair<Locale, Context> {
        val avail = _availability.value
        val activeLang = when {
            selectedLanguage == VoiceLanguage.TAMIL && avail.tamil -> VoiceLanguage.TAMIL
            selectedLanguage == VoiceLanguage.HINDI && avail.hindi -> VoiceLanguage.HINDI
            else -> VoiceLanguage.ENGLISH
        }
        val ttsLocale = if (activeLang == VoiceLanguage.ENGLISH) englishLocale else activeLang.locale
        val resLocale = if (activeLang == VoiceLanguage.ENGLISH) Locale.ENGLISH else activeLang.locale
        val config = Configuration(appContext.resources.configuration).apply {
            setLocale(resLocale)
        }
        return ttsLocale to appContext.createConfigurationContext(config)
    }

    private fun sideWord(resContext: Context, posture: Posture?): String = when (posture) {
        Posture.LEFT_SIDE -> resContext.getString(R.string.tts_side_left)
        Posture.RIGHT_SIDE -> resContext.getString(R.string.tts_side_right)
        Posture.SUPINE -> resContext.getString(R.string.tts_side_back)
        else -> resContext.getString(R.string.tts_side_other)
    }

    private fun isLocaleAvailable(engine: TextToSpeech, locale: Locale): Boolean =
        try {
            engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
        } catch (_: Throwable) {
            false
        }
}
