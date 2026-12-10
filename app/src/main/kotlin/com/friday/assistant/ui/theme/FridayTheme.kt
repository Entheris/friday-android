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

object FridayColors {
    val VoidBlack = Color(0xFF05070B)
    val HudSurface = Color(0xFF0B1018)
    val HudCard = Color(0xFF111824)
    val HudElevated = Color(0xFF172131)
    val HudBorder = Color(0xFF1F3247)
    val CyanGlow = Color(0xFF22D3EE)
    val CyanSoft = Color(0xFF67E8F9)
    val CyanDim = Color(0xFF0E4A5C)
    val TextPrimary = Color(0xFFE8F6FC)
    val TextSecondary = Color(0xFF94A8BC)
    val TextMuted = Color(0xFF62758A)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Crimson = Color(0xFFF43F5E)
}

private val FridayDarkScheme = darkColorScheme(
    primary = FridayColors.CyanGlow,
    onPrimary = FridayColors.VoidBlack,
    primaryContainer = FridayColors.CyanDim,
    onPrimaryContainer = FridayColors.CyanSoft,
    secondary = FridayColors.CyanSoft,
    onSecondary = FridayColors.VoidBlack,
    background = FridayColors.VoidBlack,
    onBackground = FridayColors.TextPrimary,
    surface = FridayColors.HudSurface,
    onSurface = FridayColors.TextPrimary,
    surfaceVariant = FridayColors.HudCard,
    onSurfaceVariant = FridayColors.TextSecondary,
    outline = FridayColors.HudBorder,
    error = FridayColors.Crimson,
    onError = Color.White,
)

private val FridayTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        letterSpacing = 0.7.sp,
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
