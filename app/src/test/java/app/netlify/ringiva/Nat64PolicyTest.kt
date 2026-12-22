package app.netlify.ringiva

import app.netlify.ringiva.sip.Nat64Policy
import org.junit.Assert.*
import org.junit.Test

/** v1.1.26 NAT64/IPv6 chain: pure policy decisions. */
class Nat64PolicyTest {

    @Test
    fun literalsDetected() {
        assertTrue(Nat64Policy.isIpv4Literal("192.168.1.1"))
        assertFalse(Nat64Policy.isIpv4Literal("256.1.1.1"))
        assertFalse(Nat64Policy.isIpv4Literal("sip.example.com"))
        assertTrue(Nat64Policy.isIpv6Literal("2001:db8::1"))
        assertTrue(Nat64Policy.isIpv6Literal("[2001:db8::1]"))
        assertFalse(Nat64Policy.isIpv6Literal("192.168.1.1"))
        assertTrue(Nat64Policy.isIpAddressLiteral("10.0.0.5"))
        assertFalse(Nat64Policy.isIpAddressLiteral("provider.example"))
    }

    @Test
    fun clatRangeDetected() {
        assertTrue(Nat64Policy.isClatIpv4Address("192.0.0.4"))
        assertTrue(Nat64Policy.isClatIpv4Address("192.0.0.7"))
        assertFalse(Nat64Policy.isClatIpv4Address("192.0.0.8"))
        assertFalse(Nat64Policy.isClatIpv4Address("192.168.1.4"))
    }

    @Test
    fun nat64LinkDetection() {
        // IPv6-only link with advertised NAT64 prefix.
        assertTrue(
            Nat64Policy.isNat64OrClatLink(
                linkAddressHosts = listOf("2409:40c0::1234"),
                hasNat64Prefix = true
            )
        )
        // CLAT 464XLAT link.
        assertTrue(
            Nat64Policy.isNat64OrClatLink(
                linkAddressHosts = listOf("192.0.0.4", "2409:40c0::1234"),
                hasNat64Prefix = false
            )
        )
        // Ordinary dual-stack Wi-Fi: not NAT64.
        assertFalse(
            Nat64Policy.isNat64OrClatLink(
                linkAddressHosts = listOf("192.168.1.50", "2409:40c0::1234"),
                hasNat64Prefix = false
            )
        )
        // IPv4-only: not NAT64.
        assertFalse(
            Nat64Policy.isNat64OrClatLink(
                linkAddressHosts = listOf("192.168.1.50"),
                hasNat64Prefix = false
            )
        )
    }

    @Test
    fun synthesizeNat64() {
        assertEquals(
            "64:ff9b::c000:201",
            Nat64Policy.synthesizeNat64Ipv6("64:ff9b::/96", "192.0.2.1")
        )
        // Non-/96 prefixes are not synthesised (honest null).
        assertNull(Nat64Policy.synthesizeNat64Ipv6("64:ff9b:1::/48", "192.0.2.1"))
        assertNull(Nat64Policy.synthesizeNat64Ipv6(null, "192.0.2.1"))
        assertNull(Nat64Policy.synthesizeNat64Ipv6("64:ff9b::/96", "not-an-ip"))
    }

    @Test
    fun rewriteDetection() {
        val msg = "SIP/2.0 200 OK\r\n" +
            "Via: SIP/2.0/UDP 192.0.0.4:5060;received=[64:ff9b::c000:0201]\r\n\r\n"
        assertNotNull(Nat64Policy.detectNat64Ipv6Rewrite(msg, "64:ff9b::/96"))
        val clean = "SIP/2.0 200 OK\r\n" +
            "Via: SIP/2.0/UDP 192.168.1.50:5060;received=203.0.113.9\r\n\r\n"
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite(clean, null))
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite(null, null))
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite("", null))
    }

    @Test
    fun preferIpv6HonoursSetting() {
        // Explicit IPv6 always.
        assertTrue(
            Nat64Policy.shouldPreferIpv6("IPv6", false, false, false, 0)
        )
        // Explicit IPv4 (default) stays IPv4 for a normal domain —
        // existing Alliance registration is untouched.
        assertFalse(
            Nat64Policy.shouldPreferIpv6("IPv4", false, false, true, 3)
        )
        // Explicit IPv4 yields only when IPv4 cannot work at all.
        assertTrue(
            Nat64Policy.shouldPreferIpv6("IPv4", true, false, false, 0)
        )
        assertTrue(
            Nat64Policy.shouldPreferIpv6("IPv4", false, true, false, 0)
        )
        assertTrue(
            Nat64Policy.shouldPreferIpv6(
                "IPv4", false, false, false, 0, forceNat64Ipv6 = true
            )
        )
        // Dual: first attempt IPv4, alternates on retry.
        assertFalse(
            Nat64Policy.shouldPreferIpv6("Dual", false, false, true, 0)
        )
        assertTrue(
            Nat64Policy.shouldPreferIpv6("Dual", false, false, true, 1)
        )
        assertFalse(
            Nat64Policy.shouldPreferIpv6("Dual", false, false, true, 2)
        )
        // Dual with IPv4-only target never goes IPv6.
        assertFalse(
            Nat64Policy.shouldPreferIpv6("Dual", false, false, false, 1)
        )
    }

    @Test
    fun viaRewriteAndMediaPolicy() {
        assertEquals(1, Nat64Policy.viaRewriteUse(false))
        assertEquals(0, Nat64Policy.viaRewriteUse(true))
        assertTrue(Nat64Policy.shouldEnableMediaIpv6(true))
        assertFalse(Nat64Policy.shouldEnableMediaIpv6(false))
        assertEquals("[2001:db8::1]", Nat64Policy.formatHostForUri("2001:db8::1"))
        assertEquals("sip.example.com", Nat64Policy.formatHostForUri("sip.example.com"))
    }
}
