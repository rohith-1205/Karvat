package karvat.app.ui

import karvat.app.data.InputSourceMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InputSourcePolicyTest {

    @Test
    fun `release builds hide Fake input and cannot enable FAKE source mode`() {
        assertFalse(InputSourcePolicy.showFakeInputOption(isDebugBuild = false))
        assertEquals(
            InputSourceMode.CAMERA,
            InputSourcePolicy.effectiveSourceMode(InputSourceMode.FAKE, isDebugBuild = false)
        )
        assertEquals(
            InputSourceMode.CAMERA,
            InputSourcePolicy.effectiveSourceMode(InputSourceMode.CAMERA, isDebugBuild = false)
        )
    }

    @Test
    fun `debug builds show Fake input and allow FAKE source mode`() {
        assertTrue(InputSourcePolicy.showFakeInputOption(isDebugBuild = true))
        assertEquals(
            InputSourceMode.FAKE,
            InputSourcePolicy.effectiveSourceMode(InputSourceMode.FAKE, isDebugBuild = true)
        )
        assertEquals(
            InputSourceMode.CAMERA,
            InputSourcePolicy.effectiveSourceMode(InputSourceMode.CAMERA, isDebugBuild = true)
        )
    }
}
