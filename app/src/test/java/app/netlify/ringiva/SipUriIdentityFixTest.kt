package app.netlify.ringiva

import app.netlify.ringiva.data.SipUriUtils
import org.junit.Assert.*
import org.junit.Test

/** v1.1.9 Fix 4 (+ CNAP) and Fix 2 dedupe: a raw SIP URI must never
 *  become the caller name — not on the incoming screen, not in call
 *  history, not in Recents. NOTE: CI runs only assembleRelease (no
 *  unit-test step), so these tests are a local safety net, not a CI
 *  gate — stated plainly. */
class SipUriIdentityFixTest {

    @Test
    fun testBuildIdentity_rejectsBracketedUriAsName() {
        // The exact bug: PJSIP gives remoteUri and remoteContact in
        // different bracket forms, and the old guard let "<sip:...>"
        // through as the display name.
        val id = SipUriUtils.buildIdentity(
            rawName = "<sip:919775663225@10.22.254.2:5060>",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            accountName = "Alliance",
            resolvedContactName = null
        )
        assertEquals("+91 97756 63225", id.displayName)
        assertEquals("", id.displayNumber)
        assertFalse(id.isKnownContact)
    }

    @Test
    fun testBuildIdentity_savedContactStillWins() {
        val id = SipUriUtils.buildIdentity(
            rawName = "<sip:919775663225@10.22.254.2:5060>",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            resolvedContactName = "Laltu"
        )
        assertEquals("Laltu", id.displayName)
        assertEquals("+91 97756 63225", id.displayNumber)
        assertTrue(id.isKnownContact)
    }

    @Test
    fun testBuildIdentity_networkNamePrecedence() {
        // CNAP: network name beats the From name, saved contact beats
        // the network name.
        val networkOnly = SipUriUtils.buildIdentity(
            rawName = "<sip:919775663225@10.22.254.2:5060>",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            networkDisplayName = "Rahul Sharma"
        )
        assertEquals("Rahul Sharma", networkOnly.displayName)
        assertEquals("+91 97756 63225", networkOnly.displayNumber)

        val savedWins = SipUriUtils.buildIdentity(
            rawName = "<sip:919775663225@10.22.254.2:5060>",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            resolvedContactName = "Laltu",
            networkDisplayName = "Rahul Sharma"
        )
        assertEquals("Laltu", savedWins.displayName)
    }

    @Test
    fun testLooksLikeSipUri() {
        assertTrue(SipUriUtils.looksLikeSipUri("<sip:919775663225@10.22.254.2:5060>"))
        assertTrue(SipUriUtils.looksLikeSipUri("sip:919775663225@10.22.254.2:5060"))
        assertTrue(SipUriUtils.looksLikeSipUri("\"Samim\" <sip:9775663225@voiphone.org>"))
        assertFalse(SipUriUtils.looksLikeSipUri("Laltu"))
        assertFalse(SipUriUtils.looksLikeSipUri("+91 97756 63225"))
        assertFalse(SipUriUtils.looksLikeSipUri(""))
    }

    @Test
    fun testExtractNetworkDisplayName() {
        val withPai = "INVITE sip:100@10.22.254.2:5060 SIP/2.0\r\n" +
            "From: <sip:919775663225@10.22.254.2:5060>\r\n" +
            "P-Asserted-Identity: \"Rahul Sharma\" <sip:919775663225@10.22.254.2:5060>\r\n" +
            "Contact: <sip:919775663225@10.22.254.2:5060>\r\n"
        assertEquals("Rahul Sharma", SipUriUtils.extractNetworkDisplayName(withPai))

        val withRpid = "INVITE sip:100@10.22.254.2:5060 SIP/2.0\r\n" +
            "Remote-Party-ID: \"Priya Nair\" <sip:919775663225@10.22.254.2:5060>;party=calling;screen=yes;privacy=off\r\n"
        assertEquals("Priya Nair", SipUriUtils.extractNetworkDisplayName(withRpid))

        // Bare URI, no display name -> null (falls back to the number).
        val barePai = "INVITE sip:100@10.22.254.2:5060 SIP/2.0\r\n" +
            "P-Asserted-Identity: <sip:919775663225@10.22.254.2:5060>\r\n"
        assertNull(SipUriUtils.extractNetworkDisplayName(barePai))

        // Privacy: id -> the name must NOT be shown.
        val private = "INVITE sip:100@10.22.254.2:5060 SIP/2.0\r\n" +
            "Privacy: id\r\n" +
            "P-Asserted-Identity: \"Rahul Sharma\" <sip:919775663225@10.22.254.2:5060>\r\n"
        assertNull(SipUriUtils.extractNetworkDisplayName(private))

        assertNull(SipUriUtils.extractNetworkDisplayName(null))
        assertNull(SipUriUtils.extractNetworkDisplayName("INVITE sip:100@x SIP/2.0\r\nFrom: <sip:1@x>\r\n"))
    }

    @Test
    fun testHistoryStoreName_neverUriNeverDuplicate() {
        assertEquals(
            "+91 97756 63225",
            SipUriUtils.historyStoreName("<sip:919775663225@10.22.254.2:5060>", "+91 97756 63225", null)
        )
        assertEquals(
            "Laltu",
            SipUriUtils.historyStoreName("Laltu", "+91 76992 53606", null)
        )
        assertEquals(
            "Samim",
            SipUriUtils.historyStoreName("", "+91 97756 63225", "Samim")
        )
        assertEquals(
            "+91 97756 63225",
            SipUriUtils.historyStoreName("+91 97756 63225", "+91 97756 63225", null)
        )
    }

    @Test
    fun testHistoryDisplay_sanitisesStoredRows() {
        // Old stored row: URI as the name -> number once, no second line.
        val uriRow = SipUriUtils.historyDisplay(
            "<sip:919775663225@10.22.254.2:5060>", "+91 97756 63225",
            "sip:919775663225@10.22.254.2:5060"
        )
        assertEquals("+91 97756 63225", uriRow.name)
        assertEquals("", uriRow.number)

        // Old stored row: number stored as both name and number.
        val dupRow = SipUriUtils.historyDisplay("+91 97756 63225", "+91 97756 63225", "")
        assertEquals("+91 97756 63225", dupRow.name)
        assertEquals("", dupRow.number)

        // Saved caller: name + number.
        val savedRow = SipUriUtils.historyDisplay("Laltu", "+91 76992 53606", "")
        assertEquals("Laltu", savedRow.name)
        assertEquals("+91 76992 53606", savedRow.number)
    }

    @Test
    fun testNormalizePhoneNumber_dedupeKey() {
        // Fix 2: two formats of one number share one dedupe key.
        assertEquals(
            SipUriUtils.normalizePhoneNumber("+917699253606"),
            SipUriUtils.normalizePhoneNumber("+91 76992 53606")
        )
        assertEquals(
            SipUriUtils.normalizePhoneNumber("+917699253606"),
            SipUriUtils.normalizePhoneNumber("+91-76992-53606")
        )
    }

    @Test
    fun testSamePhoneNumber() {
        assertTrue(SipUriUtils.samePhoneNumber("+91 97756 63225", "919775663225"))
        assertTrue(SipUriUtils.samePhoneNumber("+91 97756 63225", "9775663225"))
        assertTrue(SipUriUtils.samePhoneNumber("100", "100"))
        assertFalse(SipUriUtils.samePhoneNumber("+91 97756 63225", "+91 76992 53606"))
        // Non-numeric labels never match as "the same number".
        assertFalse(SipUriUtils.samePhoneNumber("Ringiva", "SIP Call Service"))
        assertFalse(SipUriUtils.samePhoneNumber("", "+91 97756 63225"))
    }

    @Test
    fun testNotificationDisplay_unsavedOnlyNumberOnce() {
        // The exact lock-screen bug: title was the raw URI.
        val unsaved = SipUriUtils.notificationDisplay(
            "<sip:919775663225@10.22.254.2:5060>", "+91 97756 63225"
        )
        assertEquals("+91 97756 63225", unsaved.title)
        assertEquals("", unsaved.number)

        // URI passed as the number instead of the name.
        val uriNumber = SipUriUtils.notificationDisplay(
            "", "sip:919775663225@10.22.254.2:5060"
        )
        assertEquals("+91 97756 63225", uriNumber.title)
        assertEquals("", uriNumber.number)
    }

    @Test
    fun testNotificationDisplay_savedNamePlusNumber() {
        val saved = SipUriUtils.notificationDisplay("Laltu", "+91 76992 53606")
        assertEquals("Laltu", saved.title)
        assertEquals("+91 76992 53606", saved.number)
    }

    @Test
    fun testNotificationDisplay_nonNumericLabelKept() {
        // The service-start notification ("Ringiva" / "SIP Call
        // Service") must NOT collapse into one line.
        val label = SipUriUtils.notificationDisplay("Ringiva", "SIP Call Service")
        assertEquals("Ringiva", label.title)
    }

    @Test
    fun testBuildIdentity_networkNameThatIsTheNumberIsRejected() {
        // The exact v1.1.10 bug: the provider sends the raw digits as
        // the display name (P-Asserted-Identity / From), and the old
        // guard only checked blank + looksLikeSipUri — so
        // "919775663225" became the primary name with the formatted
        // number as a duplicate second line.
        val id = SipUriUtils.buildIdentity(
            rawName = "919775663225",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            networkDisplayName = "919775663225"
        )
        assertEquals("+91 97756 63225", id.displayName)
        assertEquals("", id.displayNumber)
        assertFalse(id.isKnownContact)
    }

    @Test
    fun testBuildIdentity_numberAsNameInEveryFormatIsRejected() {
        // The same number in every format the provider / session can
        // carry it in — none of them is a name.
        for (digits in listOf("919775663225", "+919775663225", "+91 97756 63225", "9775663225")) {
            val id = SipUriUtils.buildIdentity(
                rawName = digits,
                rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
                networkDisplayName = digits
            )
            assertEquals("+91 97756 63225", id.displayName)
            assertEquals("", id.displayNumber)
        }
        // A real network name still shows.
        val named = SipUriUtils.buildIdentity(
            rawName = "Rahul Sharma",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            networkDisplayName = "Rahul Sharma"
        )
        assertEquals("Rahul Sharma", named.displayName)
        assertEquals("+91 97756 63225", named.displayNumber)
    }

    @Test
    fun testBuildIdentity_rederivationIsIdempotent() {
        // The incoming screen re-derives identity from the session
        // (remoteName = already-clean primary, remoteNumber =
        // already-clean formatted number). Deriving twice must give
        // the same clean identity — the second pass must not resurrect
        // the raw digits as a "name".
        val first = SipUriUtils.buildIdentity(
            rawName = "919775663225",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            networkDisplayName = "919775663225"
        )
        val second = SipUriUtils.buildIdentity(
            rawName = first.displayName,
            rawNumberOrUri = first.displayNumber.ifBlank { first.displayName }
        )
        assertEquals(first.displayName, second.displayName)
        assertEquals(first.displayNumber, second.displayNumber)
    }

    @Test
    fun testBuildIdentity_savedContactNamedAsDigitsIsRejected() {
        // A contact saved under the raw digits is the number, not a name.
        val id = SipUriUtils.buildIdentity(
            rawName = "919775663225",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            resolvedContactName = "919775663225"
        )
        assertEquals("+91 97756 63225", id.displayName)
        assertEquals("", id.displayNumber)
        assertTrue(id.isKnownContact)
    }

    @Test
    fun testNotificationDisplay_blankFallsBack() {
        val blank = SipUriUtils.notificationDisplay("", "")
        assertEquals("", blank.title)
        assertEquals("", blank.number)
    }
}
