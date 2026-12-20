package karvat.core.posture

import karvat.core.model.Posture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StabilizerReanchorTest {

    @Test
    fun `real turn re-anchors in 3 agreeing frames instead of waiting for full buffer turnover`() {
        val stabilizer = PostureStabilizer()
        // Prime buffer with 5 steady SUPINE frames (0°).
        for (i in 0 until 5) {
            val r = stabilizer.update3d(
                rollDeg = 0f,
                coreMinVisPres = 0.90f,
                monotonicTimeMs = i * 500L,
                sideSign = 1,
                reportLeftRight = true,
                hasSupineRef = true
            )
            if (i >= 2) assertEquals(Posture.SUPINE, r.posture)
        }

        // Feed 3 tightly-agreeing LEFT_SIDE frames (~82°). Must re-anchor and report LEFT_SIDE on frame 3!
        stabilizer.update3d(80f, 0.90f, 3_000L, 1, reportLeftRight = true, hasSupineRef = true)
        stabilizer.update3d(82f, 0.90f, 3_500L, 1, reportLeftRight = true, hasSupineRef = true)
        val r3 = stabilizer.update3d(84f, 0.90f, 4_000L, 1, reportLeftRight = true, hasSupineRef = true)
        assertEquals(Posture.LEFT_SIDE, r3.posture)
        assertEquals(3, r3.bufferSize)
    }

    @Test
    fun `single outlier does not re-anchor buffer`() {
        val stabilizer = PostureStabilizer()
        for (i in 0 until 5) {
            stabilizer.update3d(0f, 0.90f, i * 500L, 1, reportLeftRight = true, hasSupineRef = true)
        }

        val outlier = stabilizer.update3d(85f, 0.90f, 3_000L, 1, reportLeftRight = true, hasSupineRef = true)
        assertEquals(5, outlier.bufferSize)
        assertEquals(0f, outlier.medoidRollDeg!!, 1e-3f)
    }
}
