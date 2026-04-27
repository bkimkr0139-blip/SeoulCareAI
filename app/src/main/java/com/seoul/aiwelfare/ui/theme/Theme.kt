package com.seoul.aiwelfare.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// High-contrast palette for elderly accessibility
private val BrandBlue = Color(0xFF1A5FCC)
private val BrandBlueDark = Color(0xFF0E4491)
private val WarmOrange = Color(0xFFE87A00)
private val EmergencyRed = Color(0xFFC62828)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4FF),
    secondary = WarmOrange,
    onSecondary = Color.White,
    background = Color(0xFFFDFDFD),
    surface = Color.White,
    onSurface = Color(0xFF111111),
    error = EmergencyRed
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF82B1FF),
    onPrimary = Color.Black,
    background = Color(0xFF0F0F0F),
    surface = Color(0xFF1A1A1A),
    onSurface = Color(0xFFF5F5F5),
    error = Color(0xFFEF9A9A)
)

// Large, high-legibility typography for elderly users
val ElderTypography = Typography(
    displayLarge = TextStyle(fontSize = 44.sp, fontWeight = FontWeight.Bold),
    headlineLarge = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 22.sp),
    bodyMedium = TextStyle(fontSize = 20.sp),
    labelLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
)

@Composable
fun SeoulCareTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = ElderTypography,
        content = content
    )
}
