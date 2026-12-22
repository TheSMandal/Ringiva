package app.netlify.ringiva

import app.netlify.ringiva.data.SafeColor
import app.netlify.ringiva.data.preferences.PreferenceSanitizer
import org.junit.Assert.*
import org.junit.Test

/** v1.1.25 audit m-14/m-15: safe colours + preference clamping. */
class SafeColorAndPrefsTest {

    @Test
    fun parseHexForms() {
        assertEquals(0xFF5CB82AL, SafeColor.parseArgbOrNull("#5CB82A"))
        assertEquals(0xFF55CCBBL, SafeColor.parseArgbOrNull("#5CB"))
        assertEquals(0x805CB82AL, SafeColor.parseArgbOrNull("#805CB82A"))
        assertEquals(0xFF5CB82AL, SafeColor.parseArgbOrNull("5CB82A"))
    }

    @Test
    fun corruptHexNeverThrows() {
        for (bad in listOf(null, "", "not-a-colour", "#GGGGGG", "#12345", "#1234567")) {
            assertNull(bad, SafeColor.parseArgbOrNull(bad))
            assertEquals("#5CB82A", SafeColor.safeHex(bad))
        }
        assertEquals("#3B82F6", SafeColor.safeHex("#3B82F6"))
    }

    @Test
    fun avatarColourAlwaysInPalette() {
        // Includes seeds whose hashCode may be Int.MIN_VALUE-adjacent;
        // floorMod keeps the index valid for every input.
        for (seed in listOf("", "Rumi", "9775663225", "a".repeat(1000))) {
            assertTrue(SafeColor.isValidHex(SafeColor.avatarColorFor(seed)))
        }
        assertEquals(
            SafeColor.avatarColorFor("Rumi"),
            SafeColor.avatarColorFor("Rumi")
        )
    }

    @Test
    fun clamping() {
        assertEquals(96, PreferenceSanitizer.dialButtonSizeDp(500))
        assertEquals(40, PreferenceSanitizer.dialButtonSizeDp(-5))
        assertEquals(23, PreferenceSanitizer.clampHour(25))
        assertEquals(0, PreferenceSanitizer.clampMinute(-1))
        assertEquals(1.0f, PreferenceSanitizer.clampAlpha(Float.NaN))
        assertEquals(0.5f, PreferenceSanitizer.clampAlpha(0.5f))
        assertEquals("Flat", PreferenceSanitizer.validChoice(
            "Corrupt", setOf("Flat", "Glass"), "Flat"))
        assertEquals("Glass", PreferenceSanitizer.validChoice(
            "Glass", setOf("Flat", "Glass"), "Flat"))
        assertEquals("#5CB82A", PreferenceSanitizer.validColorHex("junk", "#5CB82A"))
    }
}
