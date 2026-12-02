package app.netlify.ringiva.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Dark Mode — Vivo Stock Dark (v15):
 * Pure black background (#000000), pure black surface (#000000), white
 * primary text (#FFFFFF), muted grey secondary text (#9CA3AF), dark
 * divider (#262626), Vivo call green accent (#41C364).
 */
private val DarkColorScheme = darkColorScheme(
    primary = VivoCallGreen,
    onPrimary = Color.White,
    primaryContainer = VivoToggleOnBgDark,
    onPrimaryContainer = VivoCallGreenLight,
    secondary = VivoCallGreenLight,
    onSecondary = Color.Black,
    background = VivoDarkBg,
    onBackground = VivoDarkText,
    surface = VivoDarkSurface,
    onSurface = VivoDarkText,
    surfaceVariant = VivoToggleBgDark,
    onSurfaceVariant = VivoDarkMuted,
    outline = VivoDarkBorder
)

/**
 * Light Mode — Vivo Stock Light (v15):
 * Pure white background (#FFFFFF), pure white surface (#FFFFFF), near-black
 * primary text (#111111), muted grey secondary text (#6B7280), light
 * divider (#E5E7EB), Vivo call green accent (#41C364).
 */
private val LightColorScheme = lightColorScheme(
    primary = VivoCallGreen,
    onPrimary = Color.White,
    primaryContainer = VivoToggleOnBgLight,
    onPrimaryContainer = VivoGreenText,
    secondary = VivoCallGreenLight,
    onSecondary = Color.Black,
    background = VivoLightBg,
    onBackground = VivoLightText,
    surface = VivoLightSurface,
    onSurface = VivoLightText,
    surfaceVariant = VivoToggleBgLight,
    onSurfaceVariant = VivoLightMuted,
    outline = VivoLightBorder
)

/**
 * Central theme provider for Ringiva.
 * Exactly two modes: Light and Dark (with System default convenience).
 */
@Composable
fun RingivaTheme(
    themeMode: String = "System", // "Dark", "Light", "System"
    content: @Composable () -> Unit
) {
    val systemInDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        "Dark" -> true
        "Light" -> false
        else -> systemInDark
    }

    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
