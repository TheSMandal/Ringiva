package app.netlify.ringiva.data.preferences

/**
 * Preference value validation/clamping (v1.1.25, audit m-14).
 * Pure Kotlin, no Android imports: unit-tested on the JVM.
 *
 * Restored or corrupt preferences must open with safe defaults,
 * never crash-loop the app: RingivaPreferences reads every value
 * through a type-safe getter (a wrong-typed stored value falls back
 * instead of throwing ClassCastException) and then clamps/validates
 * it here, on both load and update.
 */
object PreferenceSanitizer {

    fun clampInt(value: Int, min: Int, max: Int): Int =
        value.coerceIn(min, max)

    /** NaN / infinite alpha (corrupt float) opens fully opaque. */
    fun clampAlpha(value: Float): Float =
        if (value.isNaN() || value.isInfinite()) 1.0f
        else value.coerceIn(0.0f, 1.0f)

    fun clampHour(value: Int): Int = value.coerceIn(0, 23)
    fun clampMinute(value: Int): Int = value.coerceIn(0, 59)

    /** Stored choice when it is one of [allowed], else [default]. */
    fun validChoice(value: String?, allowed: Set<String>, default: String): String =
        if (value != null && value in allowed) value else default

    /** Non-blank stored text (capped), else [default]. */
    fun validText(value: String?, default: String, maxLength: Int = 256): String {
        val cleaned = value?.trim().orEmpty()
        return if (cleaned.isEmpty()) default else cleaned.take(maxLength)
    }

    /** Colour hex when valid, else [default]. */
    fun validColorHex(value: String?, default: String): String =
        app.netlify.ringiva.data.SafeColor.safeHex(value, default)

    // Dial-pad ranges: the customizer sliders' own bounds, widened
    // only enough that no previously saved value is silently changed
    // unless it is corrupt/out of range.
    fun dialButtonSizeDp(value: Int): Int = clampInt(value, 40, 96)
    fun dialSpacingDp(value: Int): Int = clampInt(value, 0, 32)
    fun dialCornerRadiusDp(value: Int): Int = clampInt(value, 0, 48)
    fun dialNumberFontSp(value: Int): Int = clampInt(value, 12, 48)
    fun dialLetterFontSp(value: Int): Int = clampInt(value, 5, 20)
    fun callerIdFontSp(value: Int): Int = clampInt(value, 10, 48)
    fun autoDeleteDays(value: Int): Int = clampInt(value, 0, 3650)
}
