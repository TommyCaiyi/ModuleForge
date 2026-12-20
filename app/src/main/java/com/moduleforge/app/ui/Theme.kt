package com.moduleforge.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4FF),
    onPrimary = Color(0xFF08101F),
    primaryContainer = Color(0xFF24345A),
    onPrimaryContainer = Color(0xFFD9E3FF),
    secondary = Color(0xFFFFC46B),
    onSecondary = Color(0xFF241A05),
    secondaryContainer = Color(0xFF3B2E12),
    onSecondaryContainer = Color(0xFFFFE1AF),
    background = Color(0xFF0E1116),
    onBackground = Color(0xFFE7EAF2),
    surface = Color(0xFF151A22),
    onSurface = Color(0xFFE7EAF2),
    surfaceVariant = Color(0xFF1F2632),
    onSurfaceVariant = Color(0xFFAFB8C9),
    outline = Color(0xFF3B465C),
    error = Color(0xFFFF8F8F),
    onError = Color(0xFF2B0808),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F5DA8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD8E3FF),
    onPrimaryContainer = Color(0xFF0C2346),
    secondary = Color(0xFFB4761A),
    background = Color(0xFFF7F8FB),
    onBackground = Color(0xFF14181F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF14181F),
    surfaceVariant = Color(0xFFECEFF5),
    onSurfaceVariant = Color(0xFF4B5464),
    outline = Color(0xFFC3CAD8),
    error = Color(0xFFB3261E),
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp),
)

val CodeStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 18.sp,
)

@Composable
fun ModuleForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
