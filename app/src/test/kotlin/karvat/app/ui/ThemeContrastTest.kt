package karvat.app.ui

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.pow

/** Verifies main text/background and button pairs in the dark theme meet WCAG AA (4.5:1). */
class ThemeContrastTest {

    @Test
    fun `primary and secondary text pairs meet WCAG AA contrast ratio`() {
        val pairs = listOf(
            "TextPrimary on AppBackground" to (0xF8FAFC to 0x070B14),
            "TextPrimary on SurfaceCard" to (0xF8FAFC to 0x0F1626),
            "TextPrimary on SurfaceElevated" to (0xF8FAFC to 0x162036),
            "TextSecondary on AppBackground" to (0xA5B4CB to 0x070B14),
            "TextSecondary on SurfaceCard" to (0xA5B4CB to 0x0F1626),
            "TextSecondary on SurfaceElevated" to (0xA5B4CB to 0x162036),
            "Supine teal on SurfaceCard" to (0x2DD4BF to 0x0F1626),
            "Left violet on SurfaceCard" to (0xA78BFA to 0x0F1626),
            "Right pink on SurfaceCard" to (0xF472B6 to 0x0F1626),
            "Side sky on SurfaceCard" to (0x38BDF8 to 0x0F1626),
            "Accent amber on SurfaceCard" to (0xF6B44B to 0x0F1626),
            "Success green on SurfaceCard" to (0x34D399 to 0x0F1626),
            "Danger coral on SurfaceCard" to (0xFF6B6B to 0x0F1626),
            "DarkInk on PrimaryStart button" to (0x070B14 to 0x2DD4BF),
            "DarkInk on PrimaryEnd button" to (0x070B14 to 0x38BDF8),
            "DarkInk on AmberAccent button" to (0x070B14 to 0xF6B44B),
            "DarkInk on CoralAlert button" to (0x070B14 to 0xFF6B6B),
            "DarkInk on SuccessGreen button" to (0x070B14 to 0x34D399)
        )

        for ((label, colors) in pairs) {
            val ratio = contrastRatio(colors.first, colors.second)
            assertTrue(ratio >= 4.5, "$label contrast ratio was %.2f (expected >= 4.5)".format(ratio))
        }
    }

    private fun contrastRatio(rgbA: Int, rgbB: Int): Double {
        val l1 = relativeLuminance(rgbA)
        val l2 = relativeLuminance(rgbB)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(rgb: Int): Double {
        fun channel(shift: Int): Double {
            val srgb = ((rgb shr shift) and 0xFF) / 255.0
            return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
