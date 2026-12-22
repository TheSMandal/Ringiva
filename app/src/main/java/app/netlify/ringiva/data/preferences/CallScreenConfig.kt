package app.netlify.ringiva.data.preferences

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Call-screen style: one of the 20 stock designs (see CallScreenDesigns)
 *  plus the user's customisation overrides. The design's stock tokens
 *  (background gradient, foreground, accent, button order, gesture,
 *  arrangement, end style) come from the design catalog; the fields
 *  below are the overrides the Studio saves. When an override is blank
 *  the design's stock value is used.
 *
 *  v1.1.7: `preset` is kept for migration only — it now holds the design
 *  id (e.g. "vivo"). Old preset names ("Vivo", "OPPO", ...) map to
 *  design ids via CallScreenDesigns.idForOldPreset. */
@Immutable
data class CallScreenConfig(
    val preset: String = "vivo", // design id (was: Vivo, OPPO, Motorola, Samsung, Google Pixel, Minimal Modern, Classic, Custom)
    val backgroundType: String = "Gradient", // Gradient, Solid, Image
    val solidColorHex: String = "#050B14",
    val gradientId: String = "vivo_neon", // legacy named gradients (pre-v1.1.7 configs)
    val customImageUri: String? = null,
    val buttonShape: String = "Circle", // legacy (Circle, Pill, RoundedSquare) — end style now comes from the design
    val avatarStyle: String = "GlowCircle", // GlowCircle, SquareRound, LargeCircle, Minimal, FullBleed
    val accentColorHex: String = "",
    val textColorHex: String = "",
    val showAccountBanner: Boolean = true,
    val showSipUri: Boolean = false,
    val nameSize: String = "M", // S, M, L — caller-name size override
    val gestureOverride: String = "" // "" = the design's stock gesture; else a CallGesture name
) {
    /** The selected design (falls back to Vivo for unknown ids). */
    val design: CallScreenDesign
        get() = CallScreenDesigns.byId(preset)

    /** Effective background gradient stops (stock design, unless the
     *  user picked a solid colour or a legacy named gradient). */
    val bgTop: Color
        get() = parseHexOr(design.bgTopHex, Color(0xFF101018))
    val bgBottom: Color
        get() = parseHexOr(design.bgBottomHex, Color(0xFF23232F))

    fun backgroundBrush(): Brush = when (backgroundType) {
        "Solid" -> Brush.verticalGradient(
            listOf(parseHexOr(solidColorHex, bgTop), parseHexOr(solidColorHex, bgBottom))
        )
        // "design" (or blank) = the design's own two-stop gradient.
        // A legacy named gradient id (saved before v1.1.7) keeps working.
        "Gradient" -> if (gradientId == "design" || gradientId.isBlank()) {
            Brush.verticalGradient(listOf(bgTop, bgBottom))
        } else {
            getGradientBrush(gradientId)
        }
        else -> Brush.verticalGradient(listOf(bgTop, bgBottom))
    }

    val fgColor: Color
        get() = parseHexOr(textColorHex.ifBlank { design.fgHex }, Color.White)
    val subColor: Color
        get() = parseHexOr(design.subHex, Color.White.copy(alpha = 0.75f))
    val accentColor: Color
        get() = parseHexOr(accentColorHex.ifBlank { design.accentHex }, RingivaGreenFallback)
    val declineColor: Color
        get() = parseHexOr(design.declineHex, Color(0xFFEF4444))
    val brandColor: Color
        get() = parseHexOr(design.brandHex, accentColor)

    /** Caller-name size in sp: S = stock - 4, M = stock, L = stock + 4. */
    val nameSizeSp: Float
        get() = when (nameSize) {
            "S" -> design.nameSizeSp - 4f
            "L" -> design.nameSizeSp + 4f
            else -> design.nameSizeSp
        }

    val effectiveGesture: CallGesture
        get() = try {
            if (gestureOverride.isBlank()) design.gesture
            else CallGesture.valueOf(gestureOverride)
        } catch (_: Throwable) {
            design.gesture
        }

    companion object {
        private val RingivaGreenFallback = Color(0xFF5CB82A)

        fun parseHexOr(hex: String, fallback: Color): Color {
            // SafeColor (audit m-15): corrupt stored hex can never
            // throw here; it falls back instead of crash-looping.
            val argb = app.netlify.ringiva.data.SafeColor.parseArgbOrNull(hex)
            return if (argb != null) Color(argb) else fallback
        }

        /** Stock config for one of the 20 designs (used by the Studio
         *  when the user taps a design, and by Reset). */
        fun forDesign(designId: String): CallScreenConfig {
            val design = CallScreenDesigns.byId(designId)
            return CallScreenConfig(
                preset = design.id,
                backgroundType = "Gradient",
                solidColorHex = design.bgTopHex,
                gradientId = "design",
                customImageUri = null,
                buttonShape = if (design.endStyle == EndButtonStyle.PILL) "Pill" else "Circle",
                avatarStyle = "GlowCircle",
                accentColorHex = "",
                textColorHex = "",
                showAccountBanner = true,
                showSipUri = false,
                nameSize = "M",
                gestureOverride = ""
            )
        }

        /** Legacy presets (pre-v1.1.7). Kept so saved configs still
         *  load; they now resolve to the matching new design. */
        fun getPresetConfig(presetName: String): CallScreenConfig {
            val designId = CallScreenDesigns.idForOldPreset(presetName)
            // "Custom" keeps the user's overrides; anything else is the
            // matching design's stock look.
            return if (presetName == "Custom") {
                CallScreenConfig(preset = "vivo", backgroundType = "Gradient", gradientId = "vivo_neon")
            } else {
                forDesign(designId)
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
