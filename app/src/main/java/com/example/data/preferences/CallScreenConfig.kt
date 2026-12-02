package com.example.data.preferences

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

@Immutable
data class CallScreenConfig(
    val preset: String = "Vivo", // Vivo, OPPO, Motorola, Samsung, Google Pixel, Minimal Modern, Classic, Custom
    val backgroundType: String = "Gradient", // Solid, Gradient, Image, Pattern
    val solidColorHex: String = "#050B14",
    val gradientId: String = "vivo_neon", // vivo_neon, ocean_teal, cosmic_violet, sunset_ruby, deep_night, emerald_glow
    val customImageUri: String? = null,
    val buttonShape: String = "Circle", // Circle, Pill, RoundedSquare
    val avatarStyle: String = "GlowCircle", // GlowCircle, SquareRound, LargeCircle, Minimal
    val accentColorHex: String = "#5CB82A",
    val textColorHex: String = "#FFFFFF",
    val showAccountBanner: Boolean = true,
    val showSipUri: Boolean = false
) {
    companion object {
        fun getPresetConfig(presetName: String): CallScreenConfig {
            return when (presetName) {
                "Vivo" -> CallScreenConfig(
                    preset = "Vivo",
                    backgroundType = "Gradient",
                    solidColorHex = "#050709",
                    gradientId = "vivo_neon",
                    buttonShape = "Circle",
                    avatarStyle = "GlowCircle",
                    accentColorHex = "#5CB82A",
                    textColorHex = "#FFFFFF"
                )
                "OPPO" -> CallScreenConfig(
                    preset = "OPPO",
                    backgroundType = "Gradient",
                    solidColorHex = "#0A1128",
                    gradientId = "ocean_teal",
                    buttonShape = "Pill",
                    avatarStyle = "SquareRound",
                    accentColorHex = "#10B981",
                    textColorHex = "#FFFFFF"
                )
                "Motorola" -> CallScreenConfig(
                    preset = "Motorola",
                    backgroundType = "Solid",
                    solidColorHex = "#0D0F12",
                    gradientId = "deep_night",
                    buttonShape = "Circle",
                    avatarStyle = "LargeCircle",
                    accentColorHex = "#3B82F6",
                    textColorHex = "#FFFFFF"
                )
                "Samsung" -> CallScreenConfig(
                    preset = "Samsung",
                    backgroundType = "Solid",
                    solidColorHex = "#121417",
                    gradientId = "deep_night",
                    buttonShape = "RoundedSquare",
                    avatarStyle = "SquareRound",
                    accentColorHex = "#2563EB",
                    textColorHex = "#FFFFFF"
                )
                "Google Pixel" -> CallScreenConfig(
                    preset = "Google Pixel",
                    backgroundType = "Gradient",
                    solidColorHex = "#1E1E24",
                    gradientId = "cosmic_violet",
                    buttonShape = "Circle",
                    avatarStyle = "LargeCircle",
                    accentColorHex = "#A78BFA",
                    textColorHex = "#F3F4F6"
                )
                "Minimal Modern" -> CallScreenConfig(
                    preset = "Minimal Modern",
                    backgroundType = "Solid",
                    solidColorHex = "#000000",
                    gradientId = "deep_night",
                    buttonShape = "Pill",
                    avatarStyle = "Minimal",
                    accentColorHex = "#FFFFFF",
                    textColorHex = "#E5E7EB"
                )
                "Classic" -> CallScreenConfig(
                    preset = "Classic",
                    backgroundType = "Solid",
                    solidColorHex = "#18181B",
                    gradientId = "deep_night",
                    buttonShape = "Circle",
                    avatarStyle = "LargeCircle",
                    accentColorHex = "#5CB82A",
                    textColorHex = "#FFFFFF"
                )
                else -> CallScreenConfig(
                    preset = "Custom",
                    backgroundType = "Gradient",
                    gradientId = "vivo_neon"
                )
            }
        }

        fun getGradientBrush(gradientId: String): Brush {
            return when (gradientId) {
                "vivo_neon" -> Brush.verticalGradient(
                    listOf(Color(0xFF030712), Color(0xFF064E3B), Color(0xFF022C22))
                )
                "ocean_teal" -> Brush.verticalGradient(
                    listOf(Color(0xFF021B2B), Color(0xFF042F2E), Color(0xFF0F172A))
                )
                "cosmic_violet" -> Brush.verticalGradient(
                    listOf(Color(0xFF1E1B4B), Color(0xFF0F172A), Color(0xFF030712))
                )
                "sunset_ruby" -> Brush.verticalGradient(
                    listOf(Color(0xFF450A0A), Color(0xFF1C1917), Color(0xFF0A0A0A))
                )
                "emerald_glow" -> Brush.verticalGradient(
                    listOf(Color(0xFF062817), Color(0xFF0F172A), Color(0xFF051B11))
                )
                else -> Brush.verticalGradient(
                    listOf(Color(0xFF090D16), Color(0xFF020617))
                )
            }
        }
    }
}
