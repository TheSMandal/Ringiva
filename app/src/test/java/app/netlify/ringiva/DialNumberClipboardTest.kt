package app.netlify.ringiva

import app.netlify.ringiva.ui.screens.keypad.sanitizePastedNumber
import org.junit.Assert.*
import org.junit.Test

class DialNumberClipboardTest {

    @Test
    fun testSanitize_internationalWithSpaces() {
        assertEquals("+919775663225", sanitizePastedNumber("+91 97756 63225"))
    }

    @Test
    fun testSanitize_dashesAndBrackets() {
        assertEquals("9775663225", sanitizePastedNumber("97756-63225"))
        assertEquals("+919775663225", sanitizePastedNumber("(+91) 97756 63225"))
        assertEquals("919775663225", sanitizePastedNumber("91.97756.63225"))
    }

    @Test
    fun testSanitize_shortCode() {
        assertEquals("100", sanitizePastedNumber("100"))
    }

    @Test
    fun testSanitize_rejectsNonNumbers() {
        assertNull(sanitizePastedNumber(""))
        assertNull(sanitizePastedNumber("   "))
        assertNull(sanitizePastedNumber("12"))
        assertNull(sanitizePastedNumber("1234567890123456"))
        assertNull(sanitizePastedNumber("Meeting room 402"))
        assertNull(sanitizePastedNumber("Call +91 97756 63225 tomorrow"))
    }

    @Test
    fun testSanitize_plusOnlyAtStart() {
        assertEquals("919775663225", sanitizePastedNumber("91+9775663225"))
    }
}
