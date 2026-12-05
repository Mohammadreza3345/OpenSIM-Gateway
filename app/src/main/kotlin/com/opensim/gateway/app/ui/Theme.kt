package com.opensim.gateway.app.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Brand palette: dark teal primary, blue secondary, neutral surfaces.
 * Contrast ratios target WCAG AA for body text in both schemes.
 */
private val Teal = Color(0xFF0F3D3E)
private val TealLight = Color(0xFF2A6B6C)
private val Blue = Color(0xFF1B6CA8)
private val BlueLight = Color(0xFF8FC7E8)
private val Sand = Color(0xFFF6F7F5)

private val LightColors = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC7E7E5),
    onPrimaryContainer = Color(0xFF00201F),
    secondary = Blue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5E8F7),
    onSecondaryContainer = Color(0xFF001D33),
    background = Sand,
    onBackground = Color(0xFF111413),
    surface = Color.White,
    onSurface = Color(0xFF111413),
    surfaceVariant = Color(0xFFE3E6E3),
    onSurfaceVariant = Color(0xFF434946),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = BlueLight,
    onPrimary = Color(0xFF00344F),
    primaryContainer = Color(0xFF0E4A4B),
    onPrimaryContainer = Color(0xFFC7E7E5),
    secondary = Color(0xFF9FCBEF),
    onSecondary = Color(0xFF00344F),
    background = Color(0xFF0E1211),
    onBackground = Color(0xFFE2E3E1),
    surface = Color(0xFF161B1A),
    onSurface = Color(0xFFE2E3E1),
    surfaceVariant = Color(0xFF3F4947),
    onSurfaceVariant = Color(0xFFBEC9C6),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

@Composable
fun OpenSimTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    val context = LocalContext.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = colorScheme.primary.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography(),
        content = content,
    )
}
