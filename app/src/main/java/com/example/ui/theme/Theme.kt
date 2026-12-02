package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Dark Mode:
 * Pure black background (#000000), surface (#121212), rounded cards (#1C1C1E),
 * white primary text (#FFFFFF), subtle gray secondary text (#8E8E93),
 * vibrant VoIPhone green accent (#25D366).
 */
private val DarkColorScheme = darkColorScheme(
    primary = VoiphoneGreen,
    onPrimary = Color.White,
    primaryContainer = VoiphoneGreenDark,
    onPrimaryContainer = Color.White,
    secondary = VoiphoneGreenLight,
    onSecondary = Color.Black,
    background = VoiphoneDarkBg,
    onBackground = VoiphoneDarkTextPrimary,
    surface = VoiphoneDarkSurface,
    onSurface = VoiphoneDarkTextPrimary,
    surfaceVariant = VoiphoneDarkCard,
    onSurfaceVariant = VoiphoneDarkTextSecondary,
    outline = VivoDivider
)

/**
 * Light Mode:
 * Clean bright background (#F8FAFC), surface (#FFFFFF), crisp cards (#F1F5F9),
 * dark slate primary text (#0F172A), muted slate secondary text (#64748B),
 * vibrant VoIPhone green accent (#25D366).
 */
private val LightColorScheme = lightColorScheme(
    primary = VoiphoneGreen,
    onPrimary = Color.White,
    primaryContainer = VoiphoneGreenLight,
    onPrimaryContainer = Color.Black,
    secondary = VoiphoneGreenDark,
    onSecondary = Color.White,
    background = VoiphoneLightBg,
    onBackground = VoiphoneLightTextPrimary,
    surface = VoiphoneLightSurface,
    onSurface = VoiphoneLightTextPrimary,
    surfaceVariant = VoiphoneLightCard,
    onSurfaceVariant = VoiphoneLightTextSecondary,
    outline = Color(0xFFE2E8F0)
)

/**
 * Central theme provider for VoiPhone.
 * Exactly two modes: Light and Dark (with System default convenience).
 */
@Composable
fun VoiphoneTheme(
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
