package app.netlify.ringiva.ui.components

import app.netlify.ringiva.data.preferences.DialPadConfig

object DialPadPresets {
    val presets = listOf(
        // Vivo Stock (v15, v1.1.4) — the default: flat text keys, no surface,
        // no border, no shadow. Number 28sp, letters 7sp, uniform 8dp
        // letter gap (Fix 1: every key reserves the letters line so the
        // digit "1" can never slip down again).
        DialPadConfig(
            preset = "Vivo Stock",
            buttonSizeDp = 58,
            spacingDp = 12,
            cornerRadiusDp = 8,
            numberFontSizeSp = 28,
            letterFontSizeSp = 7,
            isBold = true,
            backgroundStyle = "Flat",
            density = "Compact"
        ),
        // Steel Pro (#10) — compact squircle keys, 6dp gaps.
        // KeypadScreen uses (spacingDp / 2) as the grid gap, so 12 -> 6dp.
        DialPadConfig(
            preset = "Steel Pro",
            buttonSizeDp = 58,
            spacingDp = 12,
            cornerRadiusDp = 18,
            numberFontSizeSp = 26,
            letterFontSizeSp = 10,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Compact"
        ),
        DialPadConfig(
            preset = "Ringiva Premium",
            buttonSizeDp = 72,
            spacingDp = 14,
            cornerRadiusDp = 36,
            numberFontSizeSp = 28,
            letterFontSizeSp = 11,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "Modern",
            buttonSizeDp = 70,
            spacingDp = 12,
            cornerRadiusDp = 20,
            numberFontSizeSp = 26,
            letterFontSizeSp = 10,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "Minimal",
            buttonSizeDp = 64,
            spacingDp = 16,
            cornerRadiusDp = 32,
            numberFontSizeSp = 24,
            letterFontSizeSp = 9,
            isBold = false,
            backgroundStyle = "Flat",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "Glass Morphism",
            buttonSizeDp = 72,
            spacingDp = 14,
            cornerRadiusDp = 24,
            numberFontSizeSp = 28,
            letterFontSizeSp = 11,
            isBold = true,
            backgroundStyle = "Glass",
            transparencyAlpha = 0.85f,
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "AMOLED Pitch Black",
            buttonSizeDp = 74,
            spacingDp = 12,
            cornerRadiusDp = 37,
            numberFontSizeSp = 30,
            letterFontSizeSp = 11,
            isBold = true,
            backgroundStyle = "Outlined",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "Large Accessible",
            buttonSizeDp = 80,
            spacingDp = 10,
            cornerRadiusDp = 40,
            numberFontSizeSp = 34,
            letterFontSizeSp = 13,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Spacious"
        ),
        DialPadConfig(
            preset = "Compact Speed",
            buttonSizeDp = 60,
            spacingDp = 8,
            cornerRadiusDp = 16,
            numberFontSizeSp = 22,
            letterFontSizeSp = 9,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Compact"
        ),
        DialPadConfig(
            preset = "Rounded Classic",
            buttonSizeDp = 72,
            spacingDp = 14,
            cornerRadiusDp = 36,
            numberFontSizeSp = 28,
            letterFontSizeSp = 11,
            isBold = false,
            backgroundStyle = "Filled",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "Enterprise Professional",
            buttonSizeDp = 68,
            spacingDp = 12,
            cornerRadiusDp = 12,
            numberFontSizeSp = 26,
            letterFontSizeSp = 10,
            isBold = true,
            backgroundStyle = "Outlined",
            density = "Comfortable"
        ),
        // Original Manufacturer-Inspired Presets
        DialPadConfig(
            preset = "Vivo-Inspired Flow",
            buttonSizeDp = 72,
            spacingDp = 14,
            cornerRadiusDp = 28,
            numberFontSizeSp = 27,
            letterFontSizeSp = 11,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "OPPO-Inspired Vibrant",
            buttonSizeDp = 70,
            spacingDp = 16,
            cornerRadiusDp = 22,
            numberFontSizeSp = 28,
            letterFontSizeSp = 10,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "OnePlus-Inspired Clean",
            buttonSizeDp = 74,
            spacingDp = 12,
            cornerRadiusDp = 37,
            numberFontSizeSp = 29,
            letterFontSizeSp = 11,
            isBold = true,
            backgroundStyle = "Filled",
            density = "Comfortable"
        ),
        DialPadConfig(
            preset = "iOS-Inspired Pill",
            buttonSizeDp = 72,
            spacingDp = 18,
            cornerRadiusDp = 36,
            numberFontSizeSp = 30,
            letterFontSizeSp = 11,
            isBold = false,
            backgroundStyle = "Filled",
            density = "Spacious"
        ),
        DialPadConfig(
            preset = "Nothing-Inspired Glyph",
            buttonSizeDp = 70,
            spacingDp = 12,
            cornerRadiusDp = 8,
            numberFontSizeSp = 26,
            letterFontSizeSp = 10,
            isBold = true,
            backgroundStyle = "Glyph",
            density = "Comfortable"
        )
    )

    fun getByName(name: String): DialPadConfig {
        return presets.find { it.preset.equals(name, ignoreCase = true) } ?: presets[0]
    }
}
