package com.nasplayer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object NasColors {
    val Bg = Color(0xFF070B10)
    val Surface = Color(0xFF101823)
    val SurfaceHigh = Color(0xFF17222F)
    val Outline = Color(0xFF22303F)
    val Primary = Color(0xFF4DA3FF)
    val Teal = Color(0xFF5EEAD4)
    val Amber = Color(0xFFFFC46B)
    val Purple = Color(0xFFB79CFF)
    val Danger = Color(0xFFFF6B6B)
    val TextPrimary = Color(0xFFEAF1F8)
    val TextSecondary = Color(0xFF94A5B8)
    val Video = Color(0xFF6EA8FF)
    val Audio = Color(0xFFB79CFF)
    val Image = Color(0xFF5EEAD4)
    val Folder = Color(0xFFFFC46B)
}

private val DarkScheme = darkColorScheme(
    primary = NasColors.Primary,
    onPrimary = Color(0xFF00182B),
    primaryContainer = Color(0xFF12304C),
    onPrimaryContainer = Color(0xFFD3E7FF),
    secondary = NasColors.Teal,
    onSecondary = Color(0xFF00312C),
    secondaryContainer = Color(0xFF123B37),
    onSecondaryContainer = Color(0xFFC9FFF8),
    tertiary = NasColors.Purple,
    onTertiary = Color(0xFF1E1033),
    background = NasColors.Bg,
    onBackground = NasColors.TextPrimary,
    surface = NasColors.Surface,
    onSurface = NasColors.TextPrimary,
    surfaceVariant = NasColors.SurfaceHigh,
    onSurfaceVariant = NasColors.TextSecondary,
    surfaceContainer = NasColors.Surface,
    surfaceContainerHigh = NasColors.SurfaceHigh,
    outline = NasColors.Outline,
    outlineVariant = NasColors.Outline,
    error = NasColors.Danger,
    onError = Color(0xFF2B0000),
    errorContainer = Color(0xFF3B1414),
    onErrorContainer = Color(0xFFFFD9D9),
    scrim = Color(0xCC000000)
)

private val NasTypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
)

private val NasShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NasTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = NasTypography,
        shapes = NasShapes,
        content = content
    )
}
