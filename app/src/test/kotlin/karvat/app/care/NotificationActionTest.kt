package karvat.app.care

import karvat.app.service.NotificationActionHandler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotificationActionTest {

    @Test
    fun `notification Yes turned and No actions invoke the exact same confirm and reject callbacks`() {
        var confirms = 0
        var rejects = 0
        var pauses = 0
        var stops = 0

        assertTrue(
            NotificationActionHandler.dispatch(
                action = NotificationActionHandler.ACTION_CONFIRM_TURN,
                onConfirm = { confirms++ },
                onReject = { rejects++ },
                onPause = { pauses++ },
                onStop = { stops++ }
            )
        )
        assertTrue(
            NotificationActionHandler.dispatch(
                action = NotificationActionHandler.ACTION_REJECT_TURN,
                onConfirm = { confirms++ },
                onReject = { rejects++ },
                onPause = { pauses++ },
                onStop = { stops++ }
            )
        )
        assertTrue(
            NotificationActionHandler.dispatch(
                action = NotificationActionHandler.ACTION_PAUSE,
                onConfirm = { confirms++ },
                onReject = { rejects++ },
                onPause = { pauses++ },
                onStop = { stops++ }
            )
        )
        assertFalse(
            NotificationActionHandler.dispatch(
                action = "unknown",
                onConfirm = { confirms++ },
                onReject = { rejects++ },
                onPause = { pauses++ },
                onStop = { stops++ }
            )
        )

        assertEquals(1, confirms)
        assertEquals(1, rejects)
        assertEquals(1, pauses)
        assertEquals(0, stops)
    }
}
