package com.novadub.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class StudioPalette(
    val canvas: Color,
    val surfaceRail: Color,
    val surfacePanel: Color,
    val surfaceCard: Color,
    val surfaceElevated: Color,
    val border: Color,
    val borderStrong: Color,
    val accentCyan: Color,
    val accentCyanDim: Color,
    val accentAmber: Color,
    val accentAmberDim: Color,
    val statusGreen: Color,
    val statusGreenDim: Color,
    val statusRose: Color,
    val statusRoseDim: Color,
    val statusViolet: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color
)

val DefaultStudioPalette = StudioPalette(
    canvas = Color(0xFF0A0D12),
    surfaceRail = Color(0xFF0F131A),
    surfacePanel = Color(0xFF131822),
    surfaceCard = Color(0xFF181E2A),
    surfaceElevated = Color(0xFF202838),
    border = Color(0xFF263042),
    borderStrong = Color(0xFF36455E),
    accentCyan = Color(0xFF38BDF8),
    accentCyanDim = Color(0xFF0C2A3B),
    accentAmber = Color(0xFFF59E0B),
    accentAmberDim = Color(0xFF362409),
    statusGreen = Color(0xFF22C55E),
    statusGreenDim = Color(0xFF0B2E1A),
    statusRose = Color(0xFFF43F5E),
    statusRoseDim = Color(0xFF3A101A),
    statusViolet = Color(0xFFA78BFA),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFF9FB0C7),
    textMuted = Color(0xFF6B7D97)
)

val HighContrastStudioPalette = DefaultStudioPalette.copy(
    canvas = Color(0xFF050608),
    surfaceRail = Color(0xFF090B0F),
    surfacePanel = Color(0xFF0D1117),
    surfaceCard = Color(0xFF121822),
    border = Color(0xFF3E4C63),
    borderStrong = Color(0xFF5A6F8E),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8)
)

val LocalStudioPalette = staticCompositionLocalOf { DefaultStudioPalette }

object NovaDubTheme {
    val colors: StudioPalette
        @Composable get() = LocalStudioPalette.current
}

private val StudioTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.1.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.15.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.4.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp
    )
)

private val StudioShapes = Shapes(
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp)
)

@Composable
fun NovaDubStudioTheme(
    highContrast: Boolean = false,
    content: @Composable () -> Unit
) {
    val palette = if (highContrast) HighContrastStudioPalette else DefaultStudioPalette
    val colorScheme = darkColorScheme(
        primary = palette.accentCyan,
        onPrimary = Color(0xFF061520),
        primaryContainer = palette.accentCyanDim,
        onPrimaryContainer = palette.accentCyan,
        secondary = palette.accentAmber,
        onSecondary = Color(0xFF211402),
        secondaryContainer = palette.accentAmberDim,
        onSecondaryContainer = palette.accentAmber,
        tertiary = palette.statusViolet,
        background = palette.canvas,
        onBackground = palette.textPrimary,
        surface = palette.surfacePanel,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceCard,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.border,
        outlineVariant = palette.borderStrong,
        error = palette.statusRose,
        errorContainer = palette.statusRoseDim,
        onError = Color.White,
        onErrorContainer = palette.statusRose
    )

    CompositionLocalProvider(LocalStudioPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = StudioTypography,
            shapes = StudioShapes,
            content = content
        )
    }
}
