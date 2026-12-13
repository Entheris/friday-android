package com.friday.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.friday.assistant.core.common.ThemePreset

data class FridayPalette(
    val voidBlack: Color,
    val hudSurface: Color,
    val hudCard: Color,
    val hudElevated: Color,
    val hudBorder: Color,
    val accent: Color,
    val accentSecondary: Color,
    val accentSoft: Color,
    val accentDim: Color,
    val onAccent: Color,
    val glassFill: Color,
    val glassBorder: Color,
    val ambientGlow: Color,
)

private fun paletteFor(preset: ThemePreset): FridayPalette = when (preset) {
    ThemePreset.CYBER_VIOLET -> FridayPalette(
        voidBlack = Color(0xFF05050B),
        hudSurface = Color(0xFF0C0C18),
        hudCard = Color(0xFF131325),
        hudElevated = Color(0xFF1C1C36),
        hudBorder = Color(0xFF2B2A4D),
        accent = Color(0xFFA78BFA),
        accentSecondary = Color(0xFF6366F1),
        accentSoft = Color(0xFFE0E7FF),
        accentDim = Color(0xFF211C42),
        onAccent = Color(0xFF0B071A),
        glassFill = Color(0xCC121226),
        glassBorder = Color(0x55A78BFA),
        ambientGlow = Color(0xFF7C3AED),
    )

    ThemePreset.ARC_CYAN -> FridayPalette(
        voidBlack = Color(0xFF040812),
        hudSurface = Color(0xFF0A1222),
        hudCard = Color(0xFF101B30),
        hudElevated = Color(0xFF172744),
        hudBorder = Color(0xFF23395B),
        accent = Color(0xFF38BDF8),
        accentSecondary = Color(0xFF06B6D4),
        accentSoft = Color(0xFFE0F2FE),
        accentDim = Color(0xFF0D2840),
        onAccent = Color(0xFF03131F),
        glassFill = Color(0xCC0D182C),
        glassBorder = Color(0x5538BDF8),
        ambientGlow = Color(0xFF0284C7),
    )

    ThemePreset.LIQUID_TITANIUM -> FridayPalette(
        voidBlack = Color(0xFF050608),
        hudSurface = Color(0xFF0E1014),
        hudCard = Color(0xFF151820),
        hudElevated = Color(0xFF202530),
        hudBorder = Color(0xFF2E3442),
        accent = Color(0xFFE2E8F0),
        accentSecondary = Color(0xFF94A3B8),
        accentSoft = Color(0xFFFFFFFF),
        accentDim = Color(0xFF232834),
        onAccent = Color(0xFF080A0F),
        glassFill = Color(0xCC141820),
        glassBorder = Color(0x4DE2E8F0),
        ambientGlow = Color(0xFF64748B),
    )

    ThemePreset.CRIMSON_TECH -> FridayPalette(
        voidBlack = Color(0xFF090407),
        hudSurface = Color(0xFF140A0F),
        hudCard = Color(0xFF1D0E16),
        hudElevated = Color(0xFF2B1520),
        hudBorder = Color(0xFF432030),
        accent = Color(0xFFFB7185),
        accentSecondary = Color(0xFFE11D48),
        accentSoft = Color(0xFFFFE4E6),
        accentDim = Color(0xFF351320),
        onAccent = Color(0xFF1C040A),
        glassFill = Color(0xCC1B0D15),
        glassBorder = Color(0x55FB7185),
        ambientGlow = Color(0xFFE11D48),
    )

    ThemePreset.EMERALD_MATRIX -> FridayPalette(
        voidBlack = Color(0xFF040A08),
        hudSurface = Color(0xFF0A1612),
        hudCard = Color(0xFF10211C),
        hudElevated = Color(0xFF173028),
        hudBorder = Color(0xFF22473B),
        accent = Color(0xFF34D399),
        accentSecondary = Color(0xFF0D9488),
        accentSoft = Color(0xFFD1FAE5),
        accentDim = Color(0xFF103227),
        onAccent = Color(0xFF031710),
        glassFill = Color(0xCC0E1F19),
        glassBorder = Color(0x5534D399),
        ambientGlow = Color(0xFF059669),
    )

    ThemePreset.CYBER_PINK -> FridayPalette(
        voidBlack = Color(0xFF0A040A),
        hudSurface = Color(0xFF150915),
        hudCard = Color(0xFF200E21),
        hudElevated = Color(0xFF2E1430),
        hudBorder = Color(0xFF4A204B),
        accent = Color(0xFFF472B6),
        accentSecondary = Color(0xFFE879F9),
        accentSoft = Color(0xFFFCE7F3),
        accentDim = Color(0xFF3A1436),
        onAccent = Color(0xFF1A0416),
        glassFill = Color(0xCC1E0C1F),
        glassBorder = Color(0x55F472B6),
        ambientGlow = Color(0xFFEC4899),
    )
}

/**
 * Live reactive OLED colorway tokens. Updating [activePalette] recomposes the entire app cleanly in 1 frame.
 */
object FridayColors {
    var activePalette by mutableStateOf(paletteFor(ThemePreset.CYBER_VIOLET))
        internal set

    val VoidBlack: Color get() = activePalette.voidBlack
    val HudSurface: Color get() = activePalette.hudSurface
    val HudCard: Color get() = activePalette.hudCard
    val HudElevated: Color get() = activePalette.hudElevated
    val HudBorder: Color get() = activePalette.hudBorder

    val Accent: Color get() = activePalette.accent
    val AccentSecondary: Color get() = activePalette.accentSecondary
    val AccentSoft: Color get() = activePalette.accentSoft
    val AccentDim: Color get() = activePalette.accentDim
    val OnAccent: Color get() = activePalette.onAccent
    val GlassFill: Color get() = activePalette.glassFill
    val GlassBorder: Color get() = activePalette.glassBorder
    val AmbientGlow: Color get() = activePalette.ambientGlow

    // Compatibility aliases so shared components stay uniform across all themes
    val CyanGlow: Color get() = activePalette.accent
    val CyanSoft: Color get() = activePalette.accentSoft
    val CyanDim: Color get() = activePalette.accentDim

    val TextPrimary = Color(0xFFF5F6FA)
    val TextSecondary = Color(0xFFA2A6BE)
    val TextMuted = Color(0xFF6B708A)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Crimson = Color(0xFFFB7185)
}

private val FridayTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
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
        letterSpacing = 0.25.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.35.sp,
    ),
)

@Composable
fun FridayTheme(
    preset: ThemePreset = ThemePreset.CYBER_VIOLET,
    content: @Composable () -> Unit,
) {
    val palette = paletteFor(preset)
    if (FridayColors.activePalette != palette) {
        FridayColors.activePalette = palette
    }
    val scheme = darkColorScheme(
        primary = palette.accent,
        onPrimary = palette.onAccent,
        primaryContainer = palette.accentDim,
        onPrimaryContainer = palette.accentSoft,
        secondary = palette.accentSecondary,
        onSecondary = palette.onAccent,
        secondaryContainer = palette.accentDim,
        onSecondaryContainer = palette.accentSoft,
        background = palette.voidBlack,
        onBackground = FridayColors.TextPrimary,
        surface = palette.hudSurface,
        onSurface = FridayColors.TextPrimary,
        surfaceVariant = palette.hudCard,
        onSurfaceVariant = FridayColors.TextSecondary,
        outline = palette.hudBorder,
        error = FridayColors.Crimson,
        onError = Color(0xFF1C0409),
    )
    MaterialTheme(
        colorScheme = scheme,
        typography = FridayTypography,
        content = content,
    )
}
