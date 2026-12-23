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

    // ---- v1.1.27 caller-name hardening: placeholder labels are
    // never a real name, and history stores the contact name first.

    @Test
    fun testIsPlaceholderLabel_variantsCasingWhitespace() {
        for (label in listOf(
            "Anonymous", "Unknown", "Withheld", "Private", "Unavailable",
            // "restricted" is already an anonymous label in
            // BlockedMatcher's ANONYMOUS_USERS.
            "Restricted",
            "anonymous", "UNKNOWN", "  Withheld  ", "\"Private\"", "'Unavailable'"
        )) {
            assertTrue(label, SipUriUtils.isPlaceholderLabel(label))
        }
        // No overreach: compound labels and real names are kept.
        for (label in listOf(
            "Anonymous Caller", "Private Number", "Unknown Caller",
            "Unknowns", "Laltu", "Ringiva", ""
        )) {
            assertFalse(label, SipUriUtils.isPlaceholderLabel(label))
        }
    }

    @Test
    fun testBuildIdentity_placeholderFromNameShowsNumberOnce() {
        for (label in listOf("Anonymous", "Unknown", "Withheld", "Private", "Unavailable", "Restricted")) {
            val id = SipUriUtils.buildIdentity(
                rawName = label,
                rawNumberOrUri = "sip:919775663225@10.22.254.2:5060"
            )
            assertEquals(label, "+91 97756 63225", id.displayName)
            assertEquals(label, "", id.displayNumber)
            assertFalse(id.isKnownContact)
        }
        // Casing / whitespace / quoted embedded form.
        val messy = SipUriUtils.buildIdentity(
            rawName = "  aNoNyMoUs  ",
            rawNumberOrUri = "\"Withheld\" <sip:919775663225@10.22.254.2:5060>"
        )
        assertEquals("+91 97756 63225", messy.displayName)
        assertEquals("", messy.displayNumber)
    }

    @Test
    fun testBuildIdentity_placeholderFallsThroughPrecedence() {
        // Placeholder CNAP -> real From name.
        val fromWins = SipUriUtils.buildIdentity(
            rawName = "Rahul Sharma",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            networkDisplayName = "Anonymous"
        )
        assertEquals("Rahul Sharma", fromWins.displayName)
        assertEquals("+91 97756 63225", fromWins.displayNumber)

        // Placeholder From -> real CNAP name.
        val cnapWins = SipUriUtils.buildIdentity(
            rawName = "Unknown",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            networkDisplayName = "Rahul Sharma"
        )
        assertEquals("Rahul Sharma", cnapWins.displayName)
        assertEquals("+91 97756 63225", cnapWins.displayNumber)

        // Placeholder CNAP + From -> saved contact.
        val contactWins = SipUriUtils.buildIdentity(
            rawName = "Private",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            resolvedContactName = "Laltu",
            networkDisplayName = "Unavailable"
        )
        assertEquals("Laltu", contactWins.displayName)
        assertEquals("+91 97756 63225", contactWins.displayNumber)
        assertTrue(contactWins.isKnownContact)
    }

    @Test
    fun testBuildIdentity_contactNamedLikePlaceholder() {
        // Uniform rejection (see isPlaceholderLabel): downstream
        // surfaces carry only the resolved name, so a contact named
        // "Unknown" cannot be exempted consistently. It falls
        // through to the next precedence level, and the contact
        // match itself is still reported.
        val fellThrough = SipUriUtils.buildIdentity(
            rawName = null,
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            resolvedContactName = "Unknown",
            networkDisplayName = "Rahul Sharma"
        )
        assertEquals("Rahul Sharma", fellThrough.displayName)
        assertTrue(fellThrough.isKnownContact)

        val numberOnce = SipUriUtils.buildIdentity(
            rawName = null,
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060",
            resolvedContactName = "Unknown"
        )
        assertEquals("+91 97756 63225", numberOnce.displayName)
        assertEquals("", numberOnce.displayNumber)
        assertTrue(numberOnce.isKnownContact)
    }

    @Test
    fun testBuildIdentity_anonymousUriNoDuplicateLine() {
        // The findings' example: "Anonymous" over "anonymous" must
        // not appear — neither line is a real name or number.
        val id = SipUriUtils.buildIdentity(
            rawName = "\"Anonymous\" <sip:anonymous@anonymous.invalid>",
            rawNumberOrUri = "sip:anonymous@anonymous.invalid"
        )
        assertEquals("Unknown Caller", id.displayName)
        assertEquals("", id.displayNumber)
        assertFalse(id.isKnownContact)

        // A real name with a withheld number keeps the name, with no
        // placeholder secondary line.
        val named = SipUriUtils.buildIdentity(
            rawName = "Laltu",
            rawNumberOrUri = "sip:anonymous@anonymous.invalid",
            resolvedContactName = "Laltu"
        )
        assertEquals("Laltu", named.displayName)
        assertEquals("", named.displayNumber)
    }

    @Test
    fun testExtractNetworkDisplayName_placeholderIsNoName() {
        val placeholderPai = "INVITE sip:100@10.22.254.2:5060 SIP/2.0\r\n" +
            "P-Asserted-Identity: \"Anonymous\" <sip:anonymous@anonymous.invalid>\r\n"
        assertNull(SipUriUtils.extractNetworkDisplayName(placeholderPai))

        // Placeholder PAI does not block a real Remote-Party-ID name.
        val paiPlusRpid = "INVITE sip:100@10.22.254.2:5060 SIP/2.0\r\n" +
            "P-Asserted-Identity: \"Withheld\" <sip:919775663225@10.22.254.2:5060>\r\n" +
            "Remote-Party-ID: \"Priya Nair\" <sip:919775663225@10.22.254.2:5060>;party=calling\r\n"
        assertEquals("Priya Nair", SipUriUtils.extractNetworkDisplayName(paiPlusRpid))
    }

    @Test
    fun testNotificationDisplay_placeholderName() {
        // Placeholder name + real number: number once, no duplicate.
        val withheld = SipUriUtils.notificationDisplay("Anonymous", "+91 97756 63225")
        assertEquals("+91 97756 63225", withheld.title)
        assertEquals("", withheld.number)

        // Placeholder name + placeholder number: empty title, so the
        // builder shows its generic "Incoming Call" fallback.
        val noNumber = SipUriUtils.notificationDisplay("Anonymous", "anonymous")
        assertEquals("", noNumber.title)
        assertEquals("", noNumber.number)

        // Real name + withheld number: name only, no placeholder line.
        val named = SipUriUtils.notificationDisplay("Laltu", "anonymous")
        assertEquals("Laltu", named.title)
        assertEquals("", named.number)
    }

    @Test
    fun testHistoryStoreName_contactNameFirst() {
        // Session candidate (network/From name) vs saved contact:
        // the saved name wins, matching buildIdentity precedence.
        assertEquals(
            "Laltu",
            SipUriUtils.historyStoreName("Rahul Sharma", "+91 97756 63225", "Laltu")
        )
        // No contact: the real session candidate is still stored.
        assertEquals(
            "Rahul Sharma",
            SipUriUtils.historyStoreName("Rahul Sharma", "+91 97756 63225", null)
        )
        // Unusable contact (URI / the number itself) falls through
        // to the real candidate — never store a URI or the number
        // as the name when a real name exists.
        assertEquals(
            "Rahul Sharma",
            SipUriUtils.historyStoreName(
                "Rahul Sharma", "+91 97756 63225", "<sip:919775663225@10.22.254.2:5060>"
            )
        )
        assertEquals(
            "Rahul Sharma",
            SipUriUtils.historyStoreName("Rahul Sharma", "+91 97756 63225", "919775663225")
        )
    }

    @Test
    fun testHistoryStoreName_placeholderNeverStored() {
        // Placeholder candidate + saved contact -> contact.
        assertEquals(
            "Laltu",
            SipUriUtils.historyStoreName("Anonymous", "+91 97756 63225", "Laltu")
        )
        // Placeholder candidate, no contact -> formatted number.
        assertEquals(
            "+91 97756 63225",
            SipUriUtils.historyStoreName("  unknown ", "+91 97756 63225", null)
        )
        // Placeholder contact + real candidate -> candidate.
        assertEquals(
            "Rahul Sharma",
            SipUriUtils.historyStoreName("Rahul Sharma", "+91 97756 63225", "Unknown")
        )
        // Placeholder everywhere, no usable number -> "Unknown",
        // never the placeholder and never a URI.
        assertEquals(
            "Unknown",
            SipUriUtils.historyStoreName("Anonymous", "anonymous", null)
        )
        assertEquals(
            "Unknown",
            SipUriUtils.historyStoreName("<sip:anonymous@anonymous.invalid>", "", null)
        )
        // Genuinely blank input keeps the old blank fall-through.
        assertEquals("", SipUriUtils.historyStoreName("", "", null))
    }

    @Test
    fun testHistoryDisplay_placeholderRowsSanitised() {
        // Old stored row: placeholder name -> number once.
        val placeholderRow = SipUriUtils.historyDisplay("Anonymous", "+91 97756 63225", "")
        assertEquals("+91 97756 63225", placeholderRow.name)
        assertEquals("", placeholderRow.number)

        // Placeholder name and number -> "Unknown", once.
        val withheldRow = SipUriUtils.historyDisplay("Anonymous", "anonymous", "")
        assertEquals("Unknown", withheldRow.name)
        assertEquals("", withheldRow.number)

        // Real name, withheld number: name only.
        val namedRow = SipUriUtils.historyDisplay("Laltu", "anonymous", "")
        assertEquals("Laltu", namedRow.name)
        assertEquals("", namedRow.number)
    }

    @Test
    fun testBuildIdentity_placeholderRederivationIsIdempotent() {
        // The incoming/active screens re-derive identity from the
        // session values; deriving twice must stay clean.
        val first = SipUriUtils.buildIdentity(
            rawName = "Anonymous",
            rawNumberOrUri = "sip:919775663225@10.22.254.2:5060"
        )
        val second = SipUriUtils.buildIdentity(
            rawName = first.displayName,
            rawNumberOrUri = first.displayNumber.ifBlank { first.displayName }
        )
        assertEquals(first.displayName, second.displayName)
        assertEquals(first.displayNumber, second.displayNumber)

        val withheld = SipUriUtils.buildIdentity(
            rawName = "Anonymous",
            rawNumberOrUri = "sip:anonymous@anonymous.invalid"
        )
        val withheldAgain = SipUriUtils.buildIdentity(
            rawName = withheld.displayName,
            rawNumberOrUri = withheld.displayNumber.ifBlank { withheld.displayName }
        )
        assertEquals("Unknown Caller", withheldAgain.displayName)
        assertEquals("", withheldAgain.displayNumber)
    }
}
