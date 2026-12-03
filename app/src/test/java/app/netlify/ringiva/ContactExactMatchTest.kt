package app.netlify.ringiva

import app.netlify.ringiva.data.CallerIdResolver
import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.19): a partial dial must never resolve to a contact's name.
 * User report 2026-12-03: typing only "9775" showed contact "Rumi"
 * (saved as the FULL number 9775675823) as the call target, and the call
 * screen showed "Rumi" with number "9775".
 *
 * The live-search SUGGESTION list may still suggest Rumi for "9775"
 * (substring matching is the point of live search) — but the name must
 * never be presented as the call target, and tapping a suggestion fills
 * the full number. These tests run on the real resolver index via the
 * test-only factory (no Android context). Pure-logic tests, like the
 * other tests in this directory: CI runs only assembleRelease, so these
 * are a local safety net, not a CI gate — stated plainly.
 */
class ContactExactMatchTest {

    private val rumi = ContactEntity(name = "Rumi", primaryNumber = "9775675823")
    private val amit = ContactEntity(name = "Amit", primaryNumber = "+919876543210")

    private fun resolver(): CallerIdResolver =
        CallerIdResolver.forTest().also { it.updateCache(listOf(rumi, amit)) }

    // --- resolveExact: the reported bug ---

    @Test
    fun testPartialPrefixDoesNotResolve() {
        val r = resolver()
        // The exact reported case: 9775 is a prefix of 9775675823.
        assertNull(r.resolveExact("9775"))
        assertNull(r.resolveExact("977"))
        assertNull(r.resolveExact("97756"))
        // A longer prefix is still only a prefix.
        assertNull(r.resolveExact("97756758"))
    }

    @Test
    fun testLastSevenDoesNotResolve() {
        val r = resolver()
        // Last-7 matching is legitimate for INCOMING caller ID (resolve),
        // but must never resolve an outgoing dial.
        assertNull(r.resolveExact("675823"))
        assertNull(r.resolveExact("5675823"))
    }

    @Test
    fun testExactFullNumberResolves() {
        val r = resolver()
        assertEquals("Rumi", r.resolveExact("9775675823")?.name)
        assertEquals("Amit", r.resolveExact("+919876543210")?.name)
        assertEquals("Amit", r.resolveExact("919876543210")?.name)
    }

    @Test
    fun testNationalVsCountryCodeFormResolves() {
        val r = resolver()
        // Same number with the country code added.
        assertEquals("Rumi", r.resolveExact("+919775675823")?.name)
        assertEquals("Rumi", r.resolveExact("919775675823")?.name)
    }

    @Test
    fun testTrunkZeroFormResolves() {
        val r = resolver()
        assertEquals("Rumi", r.resolveExact("09775675823")?.name)
    }

    @Test
    fun testUnrelatedNumberDoesNotResolve() {
        val r = resolver()
        assertNull(r.resolveExact("9775999999"))
        assertNull(r.resolveExact(""))
        assertNull(r.resolveExact(null))
    }

    // --- validatedCallName: the makeCall choke point ---

    @Test
    fun testValidatedCallNameDropsClaimedNameForPartialDial() {
        val r = resolver()
        // makeCall("9775", "Rumi") — the pill's old call — must show no name.
        assertEquals("", r.validatedCallName("9775", "Rumi"))
        assertEquals("", r.validatedCallName("9775", ""))
    }

    @Test
    fun testValidatedCallNameKeepsExactMatchName() {
        val r = resolver()
        assertEquals("Rumi", r.validatedCallName("9775675823", "Rumi"))
        // No name claimed: the exact match's name is used.
        assertEquals("Rumi", r.validatedCallName("9775675823", ""))
        // A claimed name that is NOT the exact match's name is replaced
        // by the true owner's name, never shown as claimed.
        assertEquals("Rumi", r.validatedCallName("9775675823", "Somebody Else"))
    }

    @Test
    fun testValidatedCallNameEmptyForUnknownNumber() {
        val r = resolver()
        assertEquals("", r.validatedCallName("9999999999", "Rumi"))
        assertEquals("", r.validatedCallName("9999999999", ""))
    }

    // --- live search still suggests, but with the FULL number ---

    @Test
    fun testLiveSearchStillSuggestsPartialButWithFullNumber() {
        val history = listOf(
            CallRecordEntity(
                callerName = "Rumi",
                callerNumber = "9775675823",
                sipUri = "",
                accountName = "Alliance Broadband",
                callType = "Outgoing",
                timestamp = 1000L
            )
        )
        val results = DialSearch.findMatches("9775", listOf(rumi, amit), history)
        // The suggestion list still offers Rumi (that is live search's job).
        assertTrue(results.any { it.displayName == "Rumi" && it.isContact })
        // But tapping it fills the FULL stored number — never "9775".
        val contactRow = results.first { it.displayName == "Rumi" && it.isContact }
        assertEquals("9775675823", contactRow.dialNumber)
        // And the full number, once filled in, resolves exactly.
        assertEquals("Rumi", resolver().resolveExact(contactRow.dialNumber)?.name)
    }
}
