package karvat.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Core dark bedside palette
val AppBackground = Color(0xFF070B14)
val SurfaceCard = Color(0xFF0F1626)
val SurfaceElevated = Color(0xFF162036)
val StrokeSubtle = Color(0xFF24304A)

// Text hierarchy
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFFA5B4CB)
val TextMuted = Color(0xFF64748B)

// Primary, accent, semantic tokens
val PrimaryStart = Color(0xFF2DD4BF)
val PrimaryEnd = Color(0xFF38BDF8)
val PrimaryGradient = Brush.linearGradient(listOf(PrimaryStart, PrimaryEnd))

val AmberAccent = Color(0xFFF6B44B)
val SuccessGreen = Color(0xFF34D399)
val CoralAlert = Color(0xFFFF6B6B)

// Posture-specific HUD colours
val PostureTeal = Color(0xFF2DD4BF)   // Supine
val PostureViolet = Color(0xFFA78BFA) // Left side
val PosturePink = Color(0xFFF472B6)   // Right side
val PostureSky = Color(0xFF38BDF8)    // Generic Side
val PostureGrey = Color(0xFF64748B)   // No person / inactive

// Aliases kept so existing screens share the unified palette without churn.
val DeepTeal = SurfaceCard
val DeepTealSurface = SurfaceElevated
val DeepTealBorder = StrokeSubtle
val Mint = PrimaryStart
val OnTealText = TextPrimary
val OnTealMuted = TextSecondary
val DarkInk = AppBackground
val FakeBannerRed = Color(0xFFDC2626)
