package karvat.app.camera

import karvat.core.posture.BedQuad
import karvat.core.posture.BedRoi
import karvat.core.posture.Point2D
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CameraConfigMigrationTest {

    @Test
    fun `legacy rectangle save migrates to BedQuad fromRect`() {
        val migrated = CameraConfigStore.resolveBedQuad(
            schemaVersion = CameraConfigStore.SCHEMA_VERSION_LEGACY_RECT,
            tlX = null, tlY = null, trX = null, trY = null,
            brX = null, brY = null, blX = null, blY = null,
            legacyLeft = 0.15f,
            legacyTop = 0.20f,
            legacyRight = 0.85f,
            legacyBottom = 0.90f
        )

        val expected = BedQuad.fromRect(BedRoi(0.15f, 0.20f, 0.85f, 0.90f))
        assertTrue(expected.approxEquals(migrated))
    }

    @Test
    fun `schema v2 loads saved 8-float trapezoid directly`() {
        val saved = BedQuad(
            topLeft = Point2D(0.28f, 0.12f),
            topRight = Point2D(0.72f, 0.14f),
            bottomRight = Point2D(0.92f, 0.88f),
            bottomLeft = Point2D(0.08f, 0.86f)
        )
        val loaded = CameraConfigStore.resolveBedQuad(
            schemaVersion = CameraConfigStore.SCHEMA_VERSION_QUAD,
            tlX = saved.topLeft.x, tlY = saved.topLeft.y,
            trX = saved.topRight.x, trY = saved.topRight.y,
            brX = saved.bottomRight.x, brY = saved.bottomRight.y,
            blX = saved.bottomLeft.x, blY = saved.bottomLeft.y,
            legacyLeft = 0.1f, legacyTop = 0.1f, legacyRight = 0.9f, legacyBottom = 0.9f
        )

        assertTrue(saved.approxEquals(loaded))
    }

    @Test
    fun `empty store defaults to full frame and invalid v2 falls back to legacy rectangle`() {
        val empty = CameraConfigStore.resolveBedQuad(
            schemaVersion = CameraConfigStore.SCHEMA_VERSION_LEGACY_RECT,
            tlX = null, tlY = null, trX = null, trY = null,
            brX = null, brY = null, blX = null, blY = null,
            legacyLeft = null, legacyTop = null, legacyRight = null, legacyBottom = null
        )
        assertEquals(BedQuad.FULL_FRAME, empty)

        // Bowtie in v2 should be rejected and fall back to legacy rect if present.
        val fallback = CameraConfigStore.resolveBedQuad(
            schemaVersion = CameraConfigStore.SCHEMA_VERSION_QUAD,
            tlX = 0.1f, tlY = 0.1f, trX = 0.9f, trY = 0.1f,
            brX = 0.1f, brY = 0.9f, blX = 0.9f, blY = 0.9f,
            legacyLeft = 0.2f, legacyTop = 0.2f, legacyRight = 0.8f, legacyBottom = 0.8f
        )
        assertTrue(BedQuad.fromRect(BedRoi(0.2f, 0.2f, 0.8f, 0.8f)).approxEquals(fallback))
    }
}
