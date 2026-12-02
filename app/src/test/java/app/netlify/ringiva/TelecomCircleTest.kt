package app.netlify.ringiva

import app.netlify.ringiva.data.TelecomCircle
import org.junit.Assert.*
import org.junit.Test

/** v1.1.10 Recents state line: the first 4 digits of an Indian mobile
 *  map to one telecom circle ("West Bengal, India"); unknown /
 *  ambiguous series show no line — never guessed, never faked.
 *  NOTE: CI runs only assembleRelease (no unit-test step), so these
 *  tests are a local safety net, not a CI gate — stated plainly. */
class TelecomCircleTest {

    @Test
    fun testStateLine_usersNumber() {
        // The number from his screenshot: +91 97756 63225.
        assertEquals("West Bengal, India", TelecomCircle.stateLineForNumber("+91 97756 63225"))
        assertEquals("West Bengal, India", TelecomCircle.stateLineForNumber("919775663225"))
        assertEquals("West Bengal, India", TelecomCircle.stateLineForNumber("9775663225"))
        assertEquals("West Bengal, India", TelecomCircle.stateLineForNumber("09775663225"))
        assertEquals(
            "West Bengal, India",
            TelecomCircle.stateLineForNumber("<sip:919775663225@10.22.254.2:5060>")
        )
    }

    @Test
    fun testStateLine_otherKnownSeries() {
        assertEquals("Delhi, India", TelecomCircle.stateLineForNumber("98111 23456"))
        assertEquals("Kolkata, India", TelecomCircle.stateLineForNumber("+91 98300 12345"))
        assertEquals("Mumbai, India", TelecomCircle.stateLineForNumber("98200 12345"))
        assertEquals("Tamil Nadu, India", TelecomCircle.stateLineForNumber("94440 12345"))
        assertEquals("Uttar Pradesh (East), India", TelecomCircle.stateLineForNumber("90050 12345"))
        assertEquals("Uttar Pradesh (West), India", TelecomCircle.stateLineForNumber("91050 12345"))
    }

    @Test
    fun testStateLine_unknownOrAmbiguousShowsNothing() {
        // Unallocated series, ambiguous series, non-Indian numbers,
        // landlines, short codes and garbage never get a faked state.
        assertNull(TelecomCircle.stateLineForNumber("80001 23456")) // 8000 unallocated
        assertNull(TelecomCircle.stateLineForNumber("91191 23456")) // 9119 MH/UE ambiguous
        assertNull(TelecomCircle.stateLineForNumber("92671 23456")) // 9267 "UP" not a circle
        assertNull(TelecomCircle.stateLineForNumber("+1 555 019 2831"))
        assertNull(TelecomCircle.stateLineForNumber("011 2345 6789")) // Delhi landline 011
        assertNull(TelecomCircle.stateLineForNumber("100"))
        assertNull(TelecomCircle.stateLineForNumber(""))
        assertNull(TelecomCircle.stateLineForNumber(null))
        assertNull(TelecomCircle.stateLineForNumber("not a number"))
    }
}
