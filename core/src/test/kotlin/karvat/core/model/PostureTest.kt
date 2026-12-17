package karvat.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PostureTest {
    @Test
    fun `isValid matches expected contract for every Posture value`() {
        val expectedValidity = mapOf(
            Posture.SUPINE to true,
            Posture.LEFT_SIDE to true,
            Posture.RIGHT_SIDE to true,
            Posture.SIDE to true,
            Posture.UNCLEAR to false,
            Posture.NO_PERSON to false
        )

        assertEquals(expectedValidity.keys, Posture.entries.toSet())
        for (posture in Posture.entries) {
            assertEquals(
                expectedValidity.getValue(posture),
                posture.isValid,
                "Unexpected isValid for $posture"
            )
        }
    }
}
