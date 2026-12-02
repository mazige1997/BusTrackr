package com.bustrackr.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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

// “城市公交调度台”色板 · 现代蓝 + 松石绿点缀。
// 亮色：冷白底 + 高对比正文；暗色：深蓝灰底 + 柔和蓝字。
private val LightScheme = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDAE4FF),
    onPrimaryContainer = Color(0xFF0A2253),
    secondary = Color(0xFF0F766E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8F0E6),
    onSecondaryContainer = Color(0xFF00201B),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDCBB),
    onTertiaryContainer = Color(0xFF341100),
    error = Color(0xFFB3261E),
    onError = Color.White,
    background = Color(0xFFF5F7FA),
    onBackground = Color(0xFF151C2A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF151C2A),
    surfaceVariant = Color(0xFFE7ECF3),
    onSurfaceVariant = Color(0xFF545E72),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F7FA),
    surfaceContainer = Color(0xFFEFF2F7),
    surfaceContainerHigh = Color(0xFFE9EDF4),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = Color(0xFF74798A),
    outlineVariant = Color(0xFFDBE1EE),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFA9C3FF),
    onPrimary = Color(0xFF062C6D),
    primaryContainer = Color(0xFF1D4085),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFF7FD6C4),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF0E4F48),
    onSecondaryContainer = Color(0xFFC4F2E8),
    tertiary = Color(0xFFE9C08C),
    onTertiary = Color(0xFF412B00),
    tertiaryContainer = Color(0xFF5D3E00),
    onTertiaryContainer = Color(0xFFFFDCBB),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    background = Color(0xFF0E1420),
    onBackground = Color(0xFFE1E7F2),
    surface = Color(0xFF121927),
    onSurface = Color(0xFFE1E7F2),
    surfaceVariant = Color(0xFF1C2535),
    onSurfaceVariant = Color(0xFF9FABC2),
    surfaceContainerLowest = Color(0xFF0B111B),
    surfaceContainerLow = Color(0xFF161D2B),
    surfaceContainer = Color(0xFF1A2230),
    surfaceContainerHigh = Color(0xFF252D3D),
    surfaceContainerHighest = Color(0xFF303848),
    outline = Color(0xFF6C7891),
    outlineVariant = Color(0xFF2B3648),
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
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
