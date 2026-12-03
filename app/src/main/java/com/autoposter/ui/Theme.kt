package com.autoposter.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Brand {
    val Navy = Color(0xFF10285E)      // top bar
    val Blue = Color(0xFF1F55D6)      // primary actions
    val Teal = Color(0xFF0E8F8A)      // success / accents
    val Amber = Color(0xFFD98A1F)     // warnings / dry run
}

private val LightColors = lightColorScheme(
    primary = Brand.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF0B1F52),
    secondary = Brand.Teal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2F3F0),
    onSecondaryContainer = Color(0xFF053B38),
    tertiary = Brand.Amber,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEBCF),
    onTertiaryContainer = Color(0xFF4A2D00),
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF14213D),
    surface = Color.White,
    onSurface = Color(0xFF14213D),
    surfaceVariant = Color(0xFFE6EBF5),
    onSurfaceVariant = Color(0xFF4A5670),
    outline = Color(0xFF8A94A8),
    error = Color(0xFFC62828),
    errorContainer = Color(0xFFFDE0E0),
    onErrorContainer = Color(0xFF5C0A0A)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9DB8FF),
    onPrimary = Color(0xFF0B1F52),
    primaryContainer = Color(0xFF23407F),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFF55D6CF),
    onSecondary = Color(0xFF053B38),
    secondaryContainer = Color(0xFF0B524E),
    onSecondaryContainer = Color(0xFFD2F3F0),
    tertiary = Color(0xFFFFC26B),
    onTertiary = Color(0xFF4A2D00),
    tertiaryContainer = Color(0xFF5C3A00),
    onTertiaryContainer = Color(0xFFFFEBCF),
    background = Color(0xFF0D1324),
    onBackground = Color(0xFFE4E9F5),
    surface = Color(0xFF161F36),
    onSurface = Color(0xFFE4E9F5),
    surfaceVariant = Color(0xFF263250),
    onSurfaceVariant = Color(0xFFB4BEDA),
    outline = Color(0xFF6F7B99),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}
