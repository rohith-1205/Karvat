package karvat.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val KarvatColorScheme = darkColorScheme(
    primary = AmberAccent,
    onPrimary = DarkInk,
    secondary = Mint,
    onSecondary = DarkInk,
    tertiary = CoralAlert,
    onTertiary = DarkInk,
    background = DeepTeal,
    onBackground = OnTealText,
    surface = DeepTealSurface,
    onSurface = OnTealText,
    surfaceVariant = DeepTealSurface,
    onSurfaceVariant = OnTealMuted,
    outline = DeepTealBorder,
    error = CoralAlert,
    onError = DarkInk
)

private val KarvatTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 36.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.Bold
    ),
    titleMedium = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    )
)

/** High-contrast bedside theme built on deep teal, amber, mint, and coral. */
@Composable
fun KarvatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KarvatColorScheme,
        typography = KarvatTypography,
        content = content
    )
}
