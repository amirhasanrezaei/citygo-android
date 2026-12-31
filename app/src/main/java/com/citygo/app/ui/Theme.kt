package com.citygo.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.citygo.app.domain.ThemeMode

internal object Space {
    val tiny = 4.dp
    val small = 8.dp
    val medium = 12.dp
    val normal = 16.dp
    val large = 24.dp
    val wide = 32.dp
    val touch = 48.dp
    val brand = 64.dp
    val map = 340.dp
    val contentMax = 640.dp
}

private val Day = lightColorScheme(
    primary = Color(0xFF12634E), onPrimary = Color.White,
    primaryContainer = Color(0xFFD0F0DF), onPrimaryContainer = Color(0xFF123F33),
    secondary = Color(0xFF496355), secondaryContainer = Color(0xFFDFEBDE),
    tertiary = Color(0xFF835625), tertiaryContainer = Color(0xFFFFE5BD),
    background = Color(0xFFF6F9F5), surface = Color(0xFFF6F9F5),
    surfaceVariant = Color(0xFFE1EAE3), surfaceContainer = Color(0xFFEBF2EC), outline = Color(0xFF6D8075),
    onBackground = Color(0xFF19261F), onSurface = Color(0xFF19261F), onSurfaceVariant = Color(0xFF405349),
)
private val Night = darkColorScheme(
    primary = Color(0xFF9DDCBA), onPrimary = Color(0xFF0B3628),
    primaryContainer = Color(0xFF1E4738), onPrimaryContainer = Color(0xFFC7F3DA),
    secondary = Color(0xFFAAC8B7), secondaryContainer = Color(0xFF344D40),
    tertiary = Color(0xFFF2C382), tertiaryContainer = Color(0xFF64451F),
    background = Color(0xFF121D18), surface = Color(0xFF121D18),
    surfaceVariant = Color(0xFF26392F), surfaceContainer = Color(0xFF1B2A22), outline = Color(0xFF8AAB99),
    onBackground = Color(0xFFE1EEE5), onSurface = Color(0xFFE1EEE5), onSurfaceVariant = Color(0xFFB9CBBD),
)
private val CityShapes = Shapes(small = RoundedCornerShape(Space.medium), medium = RoundedCornerShape(Space.normal),
    large = RoundedCornerShape(Space.large), extraLarge = RoundedCornerShape(Space.wide))
private val CityType = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
)

@Composable internal fun CityTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && isSystemInDarkTheme())
    MaterialTheme(colorScheme = if (dark) Night else Day, typography = CityType, shapes = CityShapes, content = content)
}
