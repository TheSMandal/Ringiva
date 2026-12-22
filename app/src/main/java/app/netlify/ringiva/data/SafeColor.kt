package app.netlify.ringiva.data

/**
 * Crash-proof colour handling (v1.1.25, audit m-15). Pure Kotlin,
 * no Android imports: unit-tested on the JVM.
 *
 * Unguarded `Color.parseColor(avatarColorHex)` sites meant one
 * corrupt/restored DB value crash-looped a tab, and
 * `abs(hashCode())` is still negative for Int.MIN_VALUE, which made
 * the avatar palette index negative. UI sites should parse through
 * [parseArgbOrNull] / [safeHex] instead of parseColor directly.
 */
object SafeColor {

    const val FALLBACK_HEX = "#5CB82A" // Ringiva green

    private val PALETTE = listOf(
        "#5CB82A", "#3B82F6", "#8B5CF6", "#EC4899",
        "#F59E0B", "#10B981", "#06B6D4", "#6366F1"
    )

    /** True for #RGB, #RRGGBB and #AARRGGBB hex strings. */
    fun isValidHex(hex: String?): Boolean = parseArgbOrNull(hex) != null

    /**
     * ARGB value for a hex colour string, or null when the value is
     * missing/corrupt. Accepts #RGB, #RRGGBB, #AARRGGBB (with or
     * without '#'); anything else is null, never an exception.
     */
    fun parseArgbOrNull(hex: String?): Long? {
        val cleaned = hex?.trim()?.removePrefix("#") ?: return null
        if (cleaned.isEmpty() || cleaned.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
            return null
        }
        return try {
            when (cleaned.length) {
                3 -> {
                    val r = cleaned[0].toString().repeat(2)
                    val g = cleaned[1].toString().repeat(2)
                    val b = cleaned[2].toString().repeat(2)
                    ("FF$r$g$b").toLong(16)
                }
                6 -> ("FF$cleaned").toLong(16)
                8 -> cleaned.toLong(16)
                else -> null
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    /** The stored hex when valid, otherwise [fallback]. */
    fun safeHex(hex: String?, fallback: String = FALLBACK_HEX): String =
        if (isValidHex(hex)) hex!!.trim() else fallback

    /** Deterministic avatar colour for a name/seed. floorMod keeps
     *  the index in range even for Int.MIN_VALUE hash codes. */
    fun avatarColorFor(seed: String): String =
        PALETTE[Math.floorMod(seed.hashCode(), PALETTE.size)]
}
