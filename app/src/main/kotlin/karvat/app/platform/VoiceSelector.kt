package karvat.app.platform

import java.util.Locale

/** Pure JVM representation of an Android TTS [android.speech.tts.Voice] for offline filtering. */
data class VoiceCandidate(
    val name: String,
    val localeLanguage: String,
    val localeCountry: String,
    val networkConnectionRequired: Boolean,
    val notInstalled: Boolean,
    val embeddedSynthesis: Boolean
)

/**
 * Selects the best strictly-offline installed voice matching [targetLocale].
 *
 * WHY: Karvat has no INTERNET permission, but the TTS engine is a separate app, and reminder text
 * contains the patient alias. Therefore network voices must never be selected or fallen back to.
 */
fun selectOfflineVoice(
    candidates: List<VoiceCandidate>,
    targetLocale: Locale
): VoiceCandidate? {
    val eligible = candidates.filter { candidate ->
        !candidate.networkConnectionRequired &&
            !candidate.notInstalled &&
            candidate.localeLanguage.equals(targetLocale.language, ignoreCase = true)
    }
    if (eligible.isEmpty()) return null

    return eligible.sortedWith(
        compareByDescending<VoiceCandidate> { it.embeddedSynthesis }
            .thenByDescending {
                targetLocale.country.isNotBlank() &&
                    it.localeCountry.equals(targetLocale.country, ignoreCase = true)
            }
            .thenBy { it.name }
    ).firstOrNull()
}
