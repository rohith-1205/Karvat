package karvat.app.platform

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.Locale

class VoiceSelectorTest {

    @Test
    fun `never selects network-required or not-installed voices`() {
        val candidates = listOf(
            VoiceCandidate(
                name = "ta-in-network",
                localeLanguage = "ta",
                localeCountry = "IN",
                networkConnectionRequired = true,
                notInstalled = false,
                embeddedSynthesis = true
            ),
            VoiceCandidate(
                name = "ta-in-missing",
                localeLanguage = "ta",
                localeCountry = "IN",
                networkConnectionRequired = false,
                notInstalled = true,
                embeddedSynthesis = true
            )
        )

        assertNull(selectOfflineVoice(candidates, Locale("ta", "IN")))
    }

    @Test
    fun `prefers embedded synthesis and exact country match among offline voices`() {
        val candidates = listOf(
            VoiceCandidate(
                name = "en-us-non-embedded",
                localeLanguage = "en",
                localeCountry = "US",
                networkConnectionRequired = false,
                notInstalled = false,
                embeddedSynthesis = false
            ),
            VoiceCandidate(
                name = "en-us-embedded",
                localeLanguage = "en",
                localeCountry = "US",
                networkConnectionRequired = false,
                notInstalled = false,
                embeddedSynthesis = true
            ),
            VoiceCandidate(
                name = "en-in-embedded",
                localeLanguage = "en",
                localeCountry = "IN",
                networkConnectionRequired = false,
                notInstalled = false,
                embeddedSynthesis = true
            )
        )

        val selected = selectOfflineVoice(candidates, Locale("en", "IN"))
        assertEquals("en-in-embedded", selected?.name)
    }

    @Test
    fun `falls back to any offline voice of the same language if exact country is absent`() {
        val candidates = listOf(
            VoiceCandidate(
                name = "en-us-offline",
                localeLanguage = "en",
                localeCountry = "US",
                networkConnectionRequired = false,
                notInstalled = false,
                embeddedSynthesis = true
            )
        )

        val selected = selectOfflineVoice(candidates, Locale("en", "IN"))
        assertEquals("en-us-offline", selected?.name)
    }
}
