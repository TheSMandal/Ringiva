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
        // Explicit IPv4 yields to an IPv6 literal the user wrote
        // and to a detected NAT64 rewrite, but a single AAAA-only
        // DNS snapshot must NOT override it (v1.1.27, finding 3).
        assertTrue(
            Nat64Policy.shouldPreferIpv6("IPv4", true, false, false, 0)
        )
        assertFalse(
            Nat64Policy.shouldPreferIpv6("IPv4", false, true, false, 0)
        )
        // Unknown/legacy values are IPv4, consistent with
        // normalizeIpVersion — never silently Dual (finding 11).
        assertFalse(
            Nat64Policy.shouldPreferIpv6("banana", false, true, true, 1)
        )
        assertFalse(
            Nat64Policy.shouldPreferIpv6("", false, false, true, 1)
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
        assertEquals(1, Nat64Policy.viaRewriteUse(false, false))
        assertEquals(1, Nat64Policy.viaRewriteUse(false, true))
        // IPv4 account on a NAT64/CLAT link keeps 1 (finding 9);
        // only an IPv6 transport there turns via-rewrite off.
        assertEquals(1, Nat64Policy.viaRewriteUse(true, false))
        assertEquals(0, Nat64Policy.viaRewriteUse(true, true))
        assertTrue(Nat64Policy.shouldEnableMediaIpv6(true))
        assertFalse(Nat64Policy.shouldEnableMediaIpv6(false))
        assertEquals("[2001:db8::1]", Nat64Policy.formatHostForUri("2001:db8::1"))
        assertEquals("sip.example.com", Nat64Policy.formatHostForUri("sip.example.com"))
    }

    @Test
    fun strictLiteralValidation() {
        // IPv4: leading zeros are octal-ambiguous, never literals.
        assertFalse(Nat64Policy.isIpv4Literal("010.0.0.1"))
        assertFalse(Nat64Policy.isIpv4Literal("192.168.1"))
        assertFalse(Nat64Policy.isIpv4Literal("192.168.1.1.5"))
        assertFalse(Nat64Policy.isIpv4Literal("192.168.1.-1"))
        assertTrue(Nat64Policy.isIpv4Literal("0.0.0.0"))
        // IPv6: shapes the old hex-and-colons check accepted.
        assertFalse(Nat64Policy.isIpv6Literal("1:2:3"))
        assertFalse(Nat64Policy.isIpv6Literal(":::1"))
        assertFalse(Nat64Policy.isIpv6Literal("12345::1"))
        assertFalse(Nat64Policy.isIpv6Literal("gggg::1"))
        assertFalse(Nat64Policy.isIpv6Literal("2001:db8::1::2"))
        assertFalse(Nat64Policy.isIpv6Literal("2001:db8:1:2:3:4:5:6:7"))
        assertFalse(Nat64Policy.isIpv6Literal(":2001:db8::1"))
        assertFalse(Nat64Policy.isIpv6Literal("2001:db8::999.1.1.1"))
        assertTrue(Nat64Policy.isIpv6Literal("::"))
        assertTrue(Nat64Policy.isIpv6Literal("::1"))
        assertTrue(Nat64Policy.isIpv6Literal("fe80::1%wlan0"))
        assertTrue(Nat64Policy.isIpv6Literal("::ffff:192.0.2.1"))
        assertTrue(Nat64Policy.isIpv6Literal("0064:ff9b:0000:0000:0000:0000:c000:0201"))
    }

    @Test
    fun hostnameValidationRejectsUriBreakingShapes() {
        assertTrue(Nat64Policy.isValidDnsHostname("sip1.provider.example"))
        assertFalse(Nat64Policy.isValidDnsHostname("sip;transport=tcp.example"))
        assertFalse(Nat64Policy.isValidDnsHostname("user@sip.example"))
        assertFalse(Nat64Policy.isValidDnsHostname("sip example.com"))
        assertFalse(Nat64Policy.isValidDnsHostname("sip.example\r\nInjected: x"))
        assertFalse(Nat64Policy.isValidDnsHostname("-sip.example"))
        assertFalse(Nat64Policy.isValidDnsHostname("sip-.example"))
        assertFalse(Nat64Policy.isValidDnsHostname("sip..example"))
        assertFalse(Nat64Policy.isValidDnsHostname("sip.example."))
        assertFalse(Nat64Policy.isValidDnsHostname("999.1.1.1"))
        assertFalse(Nat64Policy.isValidDnsHostname("_sip._udp.example"))
        assertTrue(
            Nat64Policy.isValidDnsHostname(
                "_sip._udp.example", allowUnderscoreLabels = true
            )
        )
    }

    @Test
    fun synthesizeRejectsMalformedPrefixes() {
        // Host bits set in a /96 prefix: not a network address.
        assertNull(Nat64Policy.synthesizeNat64Ipv6("64:ff9b::1/96", "192.0.2.1"))
        assertNull(Nat64Policy.synthesizeNat64Ipv6("64:ff9b::/129", "192.0.2.1"))
        assertNull(Nat64Policy.synthesizeNat64Ipv6("not-a-prefix/96", "192.0.2.1"))
        assertNull(Nat64Policy.synthesizeNat64Ipv6("64:ff9b::/96", "010.0.0.1"))
        // Leading-zero and custom prefixes canonicalise.
        assertEquals(
            "64:ff9b::c000:201",
            Nat64Policy.synthesizeNat64Ipv6(
                "0064:ff9b:0000:0000:0000:0000:0000:0000/96", "192.0.2.1"
            )
        )
        assertEquals(
            "2001:db8:1:2:3:4:c000:201",
            Nat64Policy.synthesizeNat64Ipv6("2001:db8:1:2:3:4::/96", "192.0.2.1")
        )
    }

    @Test
    fun rewriteDetectionLeadingZerosEmbeddedAndFalsePositives() {
        // Leading zeros in the synthesized address.
        val leadingZeros = "SIP/2.0 200 OK\r\n" +
            "Via: SIP/2.0/UDP 192.0.0.4:5060;" +
            "received=[0064:ff9b:0000:0000:0000:0000:c000:0201]\r\n\r\n"
        assertNotNull(Nat64Policy.detectNat64Ipv6Rewrite(leadingZeros, null))
        // IPv4-embedded form.
        val embedded = "SIP/2.0 200 OK\r\n" +
            "Contact: <sip:user@[64:ff9b::192.0.2.1]:5060>\r\n\r\n"
        assertNotNull(Nat64Policy.detectNat64Ipv6Rewrite(embedded, null))
        // False positives: neighbouring prefix, /96 look-alike with
        // host bits in the prefix, and a NAT64-looking address on
        // a line that is not Via/Contact/SDP.
        val neighbour = "Via: SIP/2.0/UDP [64:ff9c::c000:201]:5060\r\n"
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite(neighbour, null))
        val lookAlike = "Via: SIP/2.0/UDP [64:ff9b:0:0:0:1::1]:5060\r\n"
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite(lookAlike, null))
        val wrongLine = "Subject: call [64:ff9b::c000:201] now\r\n"
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite(wrongLine, null))
        // Advertised custom prefix matches; a different one does not.
        val custom = "Via: SIP/2.0/UDP [2001:db8:1:2:3:4:c000:201]:5060\r\n"
        assertNotNull(
            Nat64Policy.detectNat64Ipv6Rewrite(custom, "2001:db8:1:2:3:4::/96")
        )
        assertNull(
            Nat64Policy.detectNat64Ipv6Rewrite(custom, "2001:db8:9:9:9:9::/96")
        )
        assertNull(Nat64Policy.detectNat64Ipv6Rewrite(custom, null))
    }

    @Test
    fun registrationDefaultsLeavePjsipDefaultsUntouched() {
        // Untouched RTP range: leave transportConfig unset.
        assertNull(Nat64Policy.rtpPortRangeOrNull(4000, 4050))
        assertEquals(5000L to 100L, Nat64Policy.rtpPortRangeOrNull(5000, 5100))
        // Media IPv6: default IPv4 account leaves ipv6Use unset.
        assertEquals(
            Nat64Policy.MediaIpv6UseAction.LEAVE_UNSET,
            Nat64Policy.mediaIpv6UseAction(false, "IPv4")
        )
        assertEquals(
            Nat64Policy.MediaIpv6UseAction.ENABLE,
            Nat64Policy.mediaIpv6UseAction(true, "IPv4")
        )
        assertEquals(
            Nat64Policy.MediaIpv6UseAction.DISABLE,
            Nat64Policy.mediaIpv6UseAction(false, "Dual")
        )
        // srtpSecureSignaling only written for Optional/Mandatory.
        assertFalse(Nat64Policy.shouldSetSrtpSecureSignaling("Off"))
        assertTrue(Nat64Policy.shouldSetSrtpSecureSignaling("Optional"))
        assertTrue(Nat64Policy.shouldSetSrtpSecureSignaling("Mandatory"))
    }

    @Test
    fun stunServerValidationAndPerAccountSelection() {
        assertTrue(Nat64Policy.isValidStunServer("stun.l.google.com:19302"))
        assertTrue(Nat64Policy.isValidStunServer("stun.example.com"))
        assertTrue(Nat64Policy.isValidStunServer("[2001:db8::1]:3478"))
        assertFalse(Nat64Policy.isValidStunServer(""))
        assertFalse(Nat64Policy.isValidStunServer(null))
        assertFalse(Nat64Policy.isValidStunServer("stun://evil.example:3478"))
        assertFalse(Nat64Policy.isValidStunServer("user@stun.example:3478"))
        assertFalse(Nat64Policy.isValidStunServer("stun.example:99999"))
        assertFalse(Nat64Policy.isValidStunServer("stun.example:0"))
        assertFalse(Nat64Policy.isValidStunServer("stun example:3478"))
        assertFalse(Nat64Policy.isValidStunServer("2001:db8::1"))
        // Per-account: no last-account-wins clobber, invalid
        // dropped, removal of the last ICE account = empty.
        val byAccount = mapOf(
            2L to "stun-b.example:3478",
            1L to "stun-a.example:3478",
            3L to "not a server!!"
        )
        assertEquals(
            listOf("stun-a.example:3478", "stun-b.example:3478"),
            Nat64Policy.selectEndpointStunServers(byAccount)
        )
        assertTrue(Nat64Policy.selectEndpointStunServers(emptyMap()).isEmpty())
        assertEquals(
            listOf("stun-a.example:3478"),
            Nat64Policy.selectEndpointStunServers(
                mapOf(1L to "stun-a.example:3478", 2L to "stun-a.example:3478")
            )
        )
    }

    @Test
    fun routeAdvancingFailureShapes() {
        // The timeout shapes that were dead code before (finding 4).
        assertTrue(
            Nat64Policy.isRouteAdvancingRegistrationFailure("Unregistered", 0)
        )
        assertTrue(
            Nat64Policy.isRouteAdvancingRegistrationFailure("Request Timeout", 408)
        )
        assertTrue(
            Nat64Policy.isRouteAdvancingRegistrationFailure(
                "Registration Failed (503)", 503
            )
        )
        // Auth failures never walk routes.
        assertFalse(
            Nat64Policy.isRouteAdvancingRegistrationFailure(
                "Authentication Failed", 401
            )
        )
        assertFalse(
            Nat64Policy.isRouteAdvancingRegistrationFailure(
                "Authentication Failed", 403
            )
        )
        // In-progress / success never advance.
        assertFalse(
            Nat64Policy.isRouteAdvancingRegistrationFailure("Registering", 0)
        )
        assertFalse(
            Nat64Policy.isRouteAdvancingRegistrationFailure("Registered", 200)
        )
    }

    @Test
    fun routeFallbackWalkTable() {
        // Default account (no SRV, no caller ID): never schedules;
        // PJSIP retries the direct route exactly as pre-v1.1.26.
        assertFalse(Nat64Policy.shouldScheduleRouteFallback(1, 0, false))
        // Two SRV targets, no caller ID: SRV2, then direct, then stop.
        assertTrue(Nat64Policy.shouldScheduleRouteFallback(1, 2, false))
        assertTrue(Nat64Policy.shouldScheduleRouteFallback(2, 2, false))
        assertFalse(Nat64Policy.shouldScheduleRouteFallback(3, 2, false))
        // Caller ID sent: one extra attempt, direct without headers.
        assertTrue(Nat64Policy.shouldScheduleRouteFallback(3, 2, true))
        assertFalse(Nat64Policy.shouldScheduleRouteFallback(4, 2, true))
        assertTrue(Nat64Policy.shouldScheduleRouteFallback(1, 0, true))
        assertFalse(Nat64Policy.shouldScheduleRouteFallback(2, 0, true))
        // Dual family flip: exactly one scheduled flip.
        assertTrue(
            Nat64Policy.shouldScheduleRouteFallback(
                1, 0, false, dualFamilyFlipAvailable = true
            )
        )
        assertFalse(
            Nat64Policy.shouldScheduleRouteFallback(
                2, 0, false, dualFamilyFlipAvailable = true
            )
        )
        // Caller-ID suppression only past the SRV walk.
        assertFalse(Nat64Policy.callerIdHeadersSuppressed(0, 2))
        assertFalse(Nat64Policy.callerIdHeadersSuppressed(2, 2))
        assertTrue(Nat64Policy.callerIdHeadersSuppressed(3, 2))
        assertTrue(Nat64Policy.callerIdHeadersSuppressed(1, 0))
    }
}
