package app.netlify.ringiva

import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import org.junit.Assert.*
import org.junit.Test

/** v1.1.12 Vivo-style dialer live search: digit-substring + T9 name
 *  matching over contacts + call history, with green highlight ranges
 *  mapped onto the exact display strings. Pure-logic tests (no
 *  Android framework): CI runs only assembleRelease (no unit-test
 *  step), so these are a local safety net, not a CI gate — stated
 *  plainly. */
class DialSearchTest {

    private fun contact(name: String, number: String, secondary: String? = null) =
        ContactEntity(name = name, primaryNumber = number, secondaryNumber = secondary)

    private fun record(
        name: String,
        number: String,
        type: String = "Outgoing",
        timestamp: Long = 1000L
    ) = CallRecordEntity(
        callerName = name,
        callerNumber = number,
        sipUri = "",
        accountName = "Alliance Broadband",
        callType = type,
        timestamp = timestamp
    )

    @Test
    fun testHisScreenshotQuery() {
        // His Vivo screenshot: typed "80012" -> these four matches.
        val contacts = listOf(
            contact("Abu Sufian G", "8001274049"),
            contact("Amazon Prime", "180012009011"),
            contact("Nahid", "+918001228794")
        )
        val history = listOf(
            record("18001200300", "18001200300", "Missed", 2000L)
        )
        val results = DialSearch.findMatches("80012", contacts, history)
        assertEquals(4, results.size)
        assertEquals("Abu Sufian G", results[0].displayName)
        assertEquals("Amazon Prime", results[1].displayName)
        assertEquals("Nahid", results[2].displayName)
        // "18001200300" is 11 digits starting with 18, so no Indian
        // format applies: the main line is the raw number, once.
        assertEquals("18001200300", results[3].displayName)
        // Contacts first, then history; the recent is unsaved so its
        // main line IS the formatted number, once, with no second line.
        assertTrue(results[0].isContact)
        assertFalse(results[3].isContact)
        assertEquals("", results[3].displayNumber)
        assertEquals("", results[3].callName)
        // Tap-to-call must dial the stored number, never a display string.
        assertEquals("18001200300", results[3].dialNumber)
        assertEquals("Abu Sufian G", results[0].callName)
    }

    @Test
    fun testSubstringMatchesAnywhereInNumber() {
        // "80012" inside "180012009011": the match is NOT a prefix.
        val contacts = listOf(contact("Amazon Prime", "180012009011"))
        val results = DialSearch.findMatches("80012", contacts, emptyList())
        assertEquals(1, results.size)
        // "180012009011" is 12 digits starting with 18, so no Indian
        // format applies; the display is the raw digits and the
        // highlight covers "80012" at 1..5.
        assertEquals(listOf(1..5), results[0].numberHighlight)
    }

    @Test
    fun testHighlightMapsOntoFormattedNumber() {
        val contacts = listOf(contact("Abu Sufian G", "8001274049"))
        val results = DialSearch.findMatches("80012", contacts, emptyList())
        assertEquals(1, results.size)
        // "8001274049" formats as "80012 74049": digits 0..4 are the
        // first five display chars, the space stays unhighlighted.
        assertEquals("80012 74049", results[0].displayNumber)
        assertEquals(listOf(0..4), results[0].numberHighlight)
    }

    @Test
    fun testHighlightSpanningASpace() {
        val contacts = listOf(contact("Samim Mandal", "+919775663225"))
        val results = DialSearch.findMatches("19775", contacts, emptyList())
        assertEquals(1, results.size)
        // "+91 97756 63225": matched digits 1,9,7,7,5 sit at display
        // 2,4,5,6,7 — the space at 3 splits the highlight in two.
        assertEquals("+91 97756 63225", results[0].displayNumber)
        assertEquals(listOf(2..2, 4..7), results[0].numberHighlight)
    }

    @Test
    fun testT9NameMatch() {
        // "Amit" -> A=2, M=6, I=4, T=8 -> "2648": typing "26" matches.
        val contacts = listOf(contact("Amit", "98765 43210"))
        val results = DialSearch.findMatches("26", contacts, emptyList())
        assertEquals(1, results.size)
        assertEquals("Amit", results[0].displayName)
        // Matched letters are the first two chars: A, m.
        assertEquals(listOf(0..1), results[0].nameHighlight)
        // The number does not contain "26" as digits — no number highlight.
        assertTrue(results[0].numberHighlight.isEmpty())
    }

    @Test
    fun testT9SkippedForZeroAndOne() {
        // 0 and 1 carry no letters: "01" can only match numbers.
        val contacts = listOf(contact("Amit", "9876501234"))
        val results = DialSearch.findMatches("01", contacts, emptyList())
        assertEquals(1, results.size)
        assertTrue(results[0].nameHighlight.isEmpty())
        // "01" appears in "9876501234" at digit positions 5..6, which
        // sit at display positions 6..7 ("98765 01234").
        assertEquals(listOf(6..7), results[0].numberHighlight)
    }

    @Test
    fun testContactBeatsSameNumberInHistory() {
        val contacts = listOf(contact("Abu Sufian G", "8001274049"))
        val history = listOf(record("Abu Sufian G", "8001274049", "Outgoing", 5000L))
        val results = DialSearch.findMatches("80012", contacts, history)
        assertEquals(1, results.size)
        assertTrue(results[0].isContact)
    }

    @Test
    fun testHistoryDedupedToMostRecent() {
        val history = listOf(
            record("9775663225", "9775663225", "Outgoing", 5000L),
            record("9775663225", "9775663225", "Incoming", 1000L)
        )
        val results = DialSearch.findMatches("97756", emptyList(), history)
        assertEquals(1, results.size)
        assertEquals(5000L, results[0].timestamp)
    }

    @Test
    fun testNumberAsNameIsNeverAName() {
        // Provider-sent digits as the stored name: the caller shows
        // ONLY the formatted number, and tap-to-call gets callName "".
        val history = listOf(record("919775663225", "+919775663225", "Incoming", 3000L))
        val results = DialSearch.findMatches("97756", emptyList(), history)
        assertEquals(1, results.size)
        assertEquals("+91 97756 63225", results[0].displayName)
        assertEquals("", results[0].displayNumber)
        assertEquals("", results[0].callName)
        assertEquals("West Bengal, India", results[0].stateLine)
    }

    @Test
    fun testEmptyQueryAndPlusOnlyGiveNothing() {
        val contacts = listOf(contact("Amit", "9876543210"))
        assertTrue(DialSearch.findMatches("", contacts, emptyList()).isEmpty())
        assertTrue(DialSearch.findMatches("+", contacts, emptyList()).isEmpty())
        assertTrue(DialSearch.findMatches("99999", contacts, emptyList()).isEmpty())
    }

    @Test
    fun testDigitsOnlyComparisonIgnoresFormatting() {
        // Stored with spaces/dashes, typed plain: still matches.
        val contacts = listOf(contact("Laltu", "+91 76992 53606"))
        val results = DialSearch.findMatches("76992", contacts, emptyList())
        assertEquals(1, results.size)
        assertEquals("+91 76992 53606", results[0].displayNumber)
    }
}
