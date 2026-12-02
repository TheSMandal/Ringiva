package app.netlify.ringiva

import app.netlify.ringiva.data.SipUriUtils
import org.junit.Assert.*
import org.junit.Test

class CallerIdAndSipUriTest {

    @Test
    fun testExtractUserOrNumber_variousFormats() {
        // Raw telephone numbers
        assertEquals("+919775663225", SipUriUtils.extractUserOrNumber("+919775663225"))
        assertEquals("9775663225", SipUriUtils.extractUserOrNumber("9775663225"))

        // Standard SIP URI
        assertEquals("919775663225", SipUriUtils.extractUserOrNumber("sip:919775663225@10.22.254.2"))
        assertEquals("samim", SipUriUtils.extractUserOrNumber("sip:samim@voiphone.org"))

        // Angle brackets with parameters
        assertEquals("+919775663225", SipUriUtils.extractUserOrNumber("<sip:+919775663225@10.22.254.2:5060;transport=udp>"))

        // With quotes and display name
        assertEquals("9775663225", SipUriUtils.extractUserOrNumber("\"Samim Mandal\" <sip:9775663225@voiphone.org>"))
    }

    @Test
    fun testExtractDomain() {
        assertEquals("voiphone.org", SipUriUtils.extractDomain("sip:100@voiphone.org"))
        assertEquals("sip2sip.info", SipUriUtils.extractDomain("<sip:echo@sip2sip.info:5060;transport=tcp>"))
        // IP addresses shouldn't be extracted as friendly domain names
        assertNull(SipUriUtils.extractDomain("sip:100@10.22.254.2"))
    }

    @Test
    fun testFormatDisplayNumber() {
        // Indian mobile format
        assertEquals("+91 97756 63225", SipUriUtils.formatDisplayNumber("+919775663225"))
        assertEquals("+91 97756 63225", SipUriUtils.formatDisplayNumber("919775663225"))
        assertEquals("97756 63225", SipUriUtils.formatDisplayNumber("9775663225"))

        // US format
        assertEquals("+1 (555) 019-2831", SipUriUtils.formatDisplayNumber("+15550192831"))

        // Extension / short code
        assertEquals("*43", SipUriUtils.formatDisplayNumber("*43"))
        assertEquals("100", SipUriUtils.formatDisplayNumber("100"))
        assertEquals("echo", SipUriUtils.formatDisplayNumber("echo"))
    }

    @Test
    fun testBuildIdentity_eliminatesDuplication() {
        // When contact name is known: Name is primary, formatted number is secondary
        val id1 = SipUriUtils.buildIdentity(
            rawName = null,
            rawNumberOrUri = "sip:919775663225@10.22.254.2",
            accountName = "Alliance",
            resolvedContactName = "Samim"
        )
        assertEquals("Samim", id1.displayName)
        assertEquals("+91 97756 63225", id1.displayNumber)
        assertEquals("Alliance", id1.accountOrVia)
        assertTrue(id1.isKnownContact)

        // When contact name is unknown: Formatted number is primary, secondary is NOT duplicate
        val id2 = SipUriUtils.buildIdentity(
            rawName = null,
            rawNumberOrUri = "sip:+919775663225@10.22.254.2",
            accountName = "Alliance",
            resolvedContactName = null
        )
        assertEquals("+91 97756 63225", id2.displayName)
        // Secondary should be blank (not duplicate "+91 97756 63225")
        assertEquals("", id2.displayNumber)
        assertFalse(id2.isKnownContact)
    }
}
