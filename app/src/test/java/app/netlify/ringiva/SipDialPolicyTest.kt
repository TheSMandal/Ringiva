package app.netlify.ringiva

import app.netlify.ringiva.sip.SipDialPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.23, DialDuo d1d539e): dial-URI building extracted to the
 * pure SipDialPolicy. Output for ordinary numbers must stay
 * byte-identical to the old inline code in startOutgoingCall; control
 * characters are now stripped and an empty user part is rejected
 * before PJSIP sees it.
 */
class SipDialPolicyTest {

    private val host = "10.22.254.2"

    @Test
    fun plainNumberByteIdentical() {
        assertEquals("sip:9775663225@$host",
            SipDialPolicy.formatDialUri("9775663225", host))
    }

    @Test
    fun displayFormattedNumberWhitespaceStripped() {
        // History stores "+91 97756 63225" — the URI must not contain
        // whitespace (the old Recents-redial bug).
        assertEquals("sip:+919775663225@$host",
            SipDialPolicy.formatDialUri("+91 97756 63225", host))
    }

    @Test
    fun explicitUriPassesThrough() {
        assertEquals("sip:user@pbx.example.com",
            SipDialPolicy.formatDialUri("sip:user@pbx.example.com", host))
        assertEquals("sips:user@pbx.example.com",
            SipDialPolicy.formatDialUri("sips:user@pbx.example.com", host))
    }

    @Test
    fun bareUserAtHostGetsScheme() {
        assertEquals("sip:user@pbx.example.com",
            SipDialPolicy.formatDialUri("user@pbx.example.com", host))
    }

    @Test
    fun controlCharactersStripped() {
        assertEquals("sip:9775663225@$host",
            SipDialPolicy.formatDialUri("9775\u000066\u001B3225", host))
        assertEquals("9775", SipDialPolicy.stripUnsafeControlChars("97\u007F75"))
    }

    @Test
    fun dialableUserPart() {
        assertTrue(SipDialPolicy.hasDialableUserPart("sip:9775663225@$host"))
        assertTrue(SipDialPolicy.hasDialableUserPart("sips:user@pbx.example.com"))
        assertFalse(SipDialPolicy.hasDialableUserPart("sip:@$host"))
        assertFalse(SipDialPolicy.hasDialableUserPart("sip:"))
        assertFalse(SipDialPolicy.hasDialableUserPart(""))
    }
}
