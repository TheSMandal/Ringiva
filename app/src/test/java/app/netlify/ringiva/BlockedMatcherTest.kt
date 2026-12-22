package app.netlify.ringiva

import app.netlify.ringiva.data.BlockedMatcher
import app.netlify.ringiva.data.PhoneCanonical
import org.junit.Assert.*
import org.junit.Test

/** v1.1.25 audit M-05: canonical blocked matching. */
class BlockedMatcherTest {

    @Test
    fun canonicalKeyUnifiesPresentations() {
        val key = PhoneCanonical.canonicalKey("9775663225")
        assertEquals(key, PhoneCanonical.canonicalKey("+919775663225"))
        assertEquals(key, PhoneCanonical.canonicalKey("919775663225"))
        assertEquals(key, PhoneCanonical.canonicalKey("09775663225"))
        assertEquals(key, PhoneCanonical.canonicalKey("0091 97756 63225"))
        assertEquals(key, PhoneCanonical.canonicalKey("sip:+919775663225@10.22.254.2:5060"))
    }

    @Test
    fun numberRuleMatchesEveryPresentation() {
        for (remote in listOf(
            "9775663225", "+919775663225", "919775663225", "09775663225",
            "sip:919775663225@provider.example", "\"X\" <sip:+919775663225@provider.example;transport=udp>"
        )) {
            assertTrue(remote, BlockedMatcher.matches("9775663225", "Number", remote))
        }
        assertFalse(BlockedMatcher.matches("9775663225", "Number", "9775663226"))
        assertFalse(BlockedMatcher.matches("9775663225", "Number", ""))
    }

    @Test
    fun shortCodeGuard() {
        // A short code matches only itself, never a longer number
        // that merely ends with it.
        assertTrue(BlockedMatcher.matches("12345", "Number", "12345"))
        assertFalse(BlockedMatcher.matches("12345", "Number", "91912345"))
        assertFalse(BlockedMatcher.matches("12345", "Number", "9775612345"))
    }

    @Test
    fun prefixRule() {
        assertTrue(BlockedMatcher.matches("1800", "Prefix", "180012009011"))
        assertTrue(BlockedMatcher.matches("+1800", "Prefix", "+91 1800 120 090"))
        assertTrue(BlockedMatcher.matches("919775", "Prefix", "9775663225"))
        assertTrue(BlockedMatcher.matches("9775", "Prefix", "+919775663225"))
        assertFalse(BlockedMatcher.matches("1800", "Prefix", "9775663225"))
    }

    @Test
    fun anonymousRule() {
        for (remote in listOf("", "anonymous", "sip:anonymous@provider.example",
            "unknown", "withheld", "private")) {
            assertTrue(remote, BlockedMatcher.matches("Anonymous", "Anonymous", remote))
        }
        assertFalse(BlockedMatcher.matches("Anonymous", "Anonymous", "9775663225"))
    }

    @Test
    fun sipUriRule() {
        assertTrue(BlockedMatcher.matches(
            "sip:alice@Example.com", "SipUri", "<sip:alice@example.com:5060;transport=udp>"))
        assertTrue(BlockedMatcher.matches(
            "alice@example.com", "SipUri", "sip:alice@example.com"))
        assertTrue(BlockedMatcher.matches(
            "9775663225@example.com", "SipUri", "sip:+919775663225@example.com"))
        assertFalse(BlockedMatcher.matches(
            "alice@example.com", "SipUri", "sip:bob@example.com"))
        assertFalse(BlockedMatcher.matches(
            "alice@example.com", "SipUri", "sip:alice@other.example"))
    }

    @Test
    fun dedupeAndValidation() {
        assertEquals(
            BlockedMatcher.dedupeKey("+919775663225", "Number"),
            BlockedMatcher.dedupeKey("09775663225", "Number")
        )
        assertNotNull(BlockedMatcher.validateNewRule("12", "Prefix"))
        assertNull(BlockedMatcher.validateNewRule("1800", "Prefix"))
        assertNull(BlockedMatcher.validateNewRule("", "Anonymous"))
        assertNotNull(BlockedMatcher.validateNewRule("", "Number"))
    }
}
