package com.friday.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Modernized minimalist OLED colorway: Deep Carbon Graphite + Luminous Warm Stark Amber / Champagne Gold.
 */
object FridayColors {
    val VoidBlack = Color(0xFF070709)
    val HudSurface = Color(0xFF0E0E12)
    val HudCard = Color(0xFF141419)
    val HudElevated = Color(0xFF1C1C23)
    val HudBorder = Color(0xFF25252E)

    // Primary luminous warm amber / champagne gold accent (Stark / FRIDAY aesthetic)
    val Accent = Color(0xFFF5A524)
    val AccentSoft = Color(0xFFFDE68A)
    val AccentDim = Color(0xFF2A2112)

    // Compatibility aliases so shared components stay crisp and uniform
    val CyanGlow = Accent
    val CyanSoft = AccentSoft
    val CyanDim = AccentDim

    val TextPrimary = Color(0xFFF4F4F6)
    val TextSecondary = Color(0xFF9C9CA8)
    val TextMuted = Color(0xFF636370)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Crimson = Color(0xFFFB7185)
}

private val FridayDarkScheme = darkColorScheme(
    primary = FridayColors.Accent,
    onPrimary = Color(0xFF140D02),
    primaryContainer = FridayColors.AccentDim,
    onPrimaryContainer = FridayColors.AccentSoft,
    secondary = FridayColors.AccentSoft,
    onSecondary = Color(0xFF140D02),
    secondaryContainer = FridayColors.AccentDim,
    onSecondaryContainer = FridayColors.AccentSoft,
    background = FridayColors.VoidBlack,
    onBackground = FridayColors.TextPrimary,
    surface = FridayColors.HudSurface,
    onSurface = FridayColors.TextPrimary,
    surfaceVariant = FridayColors.HudCard,
    onSurfaceVariant = FridayColors.TextSecondary,
    outline = FridayColors.HudBorder,
    error = FridayColors.Crimson,
    onError = Color(0xFF1C0409),
)

private val FridayTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.3.sp,
    ),
)

@Composable
fun FridayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FridayDarkScheme,
        typography = FridayTypography,
        content = content,
    )
}
