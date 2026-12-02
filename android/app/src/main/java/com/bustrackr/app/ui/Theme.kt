package com.bustrackr.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 来自 DESIGN.md 的“城市公交调度台”色板，按 MD3 角色重新映射。
private val LightScheme = lightColorScheme(
    primary = Color(0xFF2459C8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF001B43),
    secondary = Color(0xFF2E6F68),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC6EDE3),
    onSecondaryContainer = Color(0xFF00201D),
    tertiary = Color(0xFF76529B),
    onTertiary = Color.White,
    error = Color(0xFFB3261E),
    onError = Color.White,
    background = Color(0xFFF7F9FD),
    onBackground = Color(0xFF121B2E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF121B2E),
    surfaceVariant = Color(0xFFE8ECF5),
    onSurfaceVariant = Color(0xFF52617A),
    outline = Color(0xFF76839A),
    outlineVariant = Color(0xFFD8DEEA),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFA8C7FF),
    onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF24477C),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFF7AD0BE),
    onSecondary = Color(0xFF003A34),
    secondaryContainer = Color(0xFF1D524B),
    onSecondaryContainer = Color(0xFFC6EDE3),
    tertiary = Color(0xFFD0B0F5),
    onTertiary = Color(0xFF3E2159),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE8EEF9),
    surface = Color(0xFF121B2E),
    onSurface = Color(0xFFE8EEF9),
    surfaceVariant = Color(0xFF1C2942),
    onSurfaceVariant = Color(0xFFA5B3CC),
    outline = Color(0xFF8A9BB8),
    outlineVariant = Color(0xFF3B4A66),
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 14.sp),
    bodyMedium = TextStyle(fontSize = 13.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp),
)

private val AppShapes = Shapes(
    small = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
)

@Composable
fun BusTrackrTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val scheme: ColorScheme = if (dark) DarkScheme else LightScheme
    MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
}
