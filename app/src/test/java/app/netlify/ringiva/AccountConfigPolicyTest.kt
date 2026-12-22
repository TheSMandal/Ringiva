package app.netlify.ringiva

import app.netlify.ringiva.data.AccountConfigPolicy
import app.netlify.ringiva.data.AccountFormPolicy
import app.netlify.ringiva.data.entity.SipAccountEntity
import org.junit.Assert.*
import org.junit.Test

/** v1.1.25 audit R-13/M-39/m-18: account settings mapping. */
class AccountConfigPolicyTest {

    private fun account(
        regExpiry: Int = 3600,
        keepAlive: Boolean = true,
        displayName: String = "",
        callerId: String = "",
        userAgent: String = "Ringiva/1.0 (Android)",
        isDefault: Boolean = true,
        isEnabled: Boolean = true
    ) = SipAccountEntity(
        id = 1,
        accountName = "Alliance",
        sipUsername = "9775663225",
        authUsername = "9775663225",
        passwordEncrypted = "cipher",
        sipDomain = "provider.example",
        displayName = displayName,
        callerId = callerId,
        isDefault = isDefault,
        isEnabled = isEnabled,
        regExpiry = regExpiry,
        keepAlive = keepAlive,
        userAgent = userAgent
    )

    @Test
    fun expiryWiredAndClamped() {
        assertEquals(3600, AccountConfigPolicy.effective(account(), "provider.example", "1.1.25").timeoutSec)
        assertEquals(60, AccountConfigPolicy.effective(account(regExpiry = 10), "provider.example", "1.1.25").timeoutSec)
        assertEquals(7200, AccountConfigPolicy.effective(account(regExpiry = 99999), "provider.example", "1.1.25").timeoutSec)
        // 180 expiry keeps the old refresh behaviour exactly.
        val old = AccountConfigPolicy.effective(account(regExpiry = 180), "provider.example", "1.1.25")
        assertEquals(90, old.delayBeforeRefreshSec)
    }

    @Test
    fun keepAliveWired() {
        assertEquals(15L, AccountConfigPolicy.effective(account(keepAlive = true), "h", "1.1.25").udpKeepAliveIntervalSec)
        assertEquals(0L, AccountConfigPolicy.effective(account(keepAlive = false), "h", "1.1.25").udpKeepAliveIntervalSec)
    }

    @Test
    fun displayNameInIdUriCallerIdNeverSubstituted() {
        val eff = AccountConfigPolicy.effective(
            account(displayName = "Samim Mandal", callerId = "180012009011"),
            "provider.example", "1.1.25"
        )
        assertEquals("\"Samim Mandal\" <sip:9775663225@provider.example>", eff.idUri)
        // v1.1.26: CLI travels as PAI/RPID headers, never in idUri.
        assertEquals("180012009011", eff.callerId)
        val bare = AccountConfigPolicy.effective(account(), "provider.example", "1.1.25")
        assertEquals("sip:9775663225@provider.example", bare.idUri)
        assertEquals("", bare.callerId)
    }

    @Test
    fun callerIdSanitised() {
        assertEquals("+919775663225", AccountConfigPolicy.sanitizeCallerId(" +91 97756-63225 "))
        assertEquals("180012009011", AccountConfigPolicy.sanitizeCallerId("180012009011"))
        // Header-injection attempts are stripped to digits/+ only.
        assertEquals("123", AccountConfigPolicy.sanitizeCallerId("123\r\nInjected: x"))
        assertEquals("", AccountConfigPolicy.sanitizeCallerId("abc"))
        assertEquals("", AccountConfigPolicy.sanitizeCallerId(""))
    }

    @Test
    fun srtpAndIpVersionNormalised() {
        assertEquals("Off", AccountConfigPolicy.normalizeSrtpMode("off"))
        assertEquals("Optional", AccountConfigPolicy.normalizeSrtpMode("OPTIONAL"))
        assertEquals("Mandatory", AccountConfigPolicy.normalizeSrtpMode("Mandatory"))
        assertEquals("Off", AccountConfigPolicy.normalizeSrtpMode("garbage"))
        assertEquals("IPv4", AccountConfigPolicy.normalizeIpVersion("ipv4"))
        assertEquals("IPv6", AccountConfigPolicy.normalizeIpVersion("IPv6"))
        assertEquals("Dual", AccountConfigPolicy.normalizeIpVersion("dual-stack"))
        assertEquals("IPv4", AccountConfigPolicy.normalizeIpVersion(""))
    }

    @Test
    fun displayNameEscaped() {
        val eff = AccountConfigPolicy.effective(
            account(displayName = "A \"B\" <C>\r\nInjected: x"),
            "provider.example", "1.1.25"
        )
        assertFalse(eff.idUri.contains("\r"))
        assertFalse(eff.idUri.contains("\n"))
        assertTrue(eff.idUri.contains("\\\"B\\\""))
    }

    @Test
    fun staleUserAgentNormalisedCustomKept() {
        assertEquals(
            "Ringiva/1.1.25 (Android; Kotlin)",
            AccountConfigPolicy.effectiveUserAgent("Ringiva/1.0 (Android; Samim Mandal)", "1.1.25")
        )
        assertEquals(
            "MySoftphone/3.0",
            AccountConfigPolicy.effectiveUserAgent("MySoftphone/3.0", "1.1.25")
        )
        assertEquals(
            "Ringiva/1.1.25 (Android; Kotlin)",
            AccountConfigPolicy.effectiveUserAgent("", "1.1.25")
        )
    }

    @Test
    fun endpointUserAgentPrefersEnabledDefault() {
        val accounts = listOf(
            account(userAgent = "DisabledDefault/1", isDefault = true, isEnabled = false),
            account(userAgent = "Enabled/1", isDefault = false, isEnabled = true)
        )
        assertEquals("Enabled/1", AccountConfigPolicy.endpointUserAgent(accounts, "1.1.25"))
    }

    private fun fields(
        accountName: String = "Alliance",
        sipPortText: String = "5060",
        regIntervalText: String = "3600",
        iceEnabled: Boolean = false,
        turnServer: String = "",
        ipVersion: String = "IPv4"
    ) = AccountFormPolicy.FormFields(
        accountName = accountName,
        sipUsername = "9775663225",
        authUsername = "",
        passwordEncrypted = "cipher",
        sipDomain = "provider.example",
        registrar = "",
        sipServer = "",
        outboundProxy = "",
        sipPortText = sipPortText,
        displayName = "Samim",
        callerId = "",
        transport = "UDP",
        isDefault = true,
        isEnabled = true,
        regIntervalText = regIntervalText,
        stunServer = "stun.l.google.com:19302",
        rport = true,
        keepAlive = true,
        dnsSrv = true,
        userAgent = "Ringiva/1.1.25 (Android)",
        iceEnabled = iceEnabled,
        turnServer = turnServer,
        turnUsername = "turnuser",
        turnPasswordEncrypted = "turncipher",
        srtpMode = "Optional",
        ipVersion = ipVersion
    )

    @Test
    fun formBuildPreservesHiddenFields() {
        val existing = account().copy(
            sipProxy = "proxy.example",
            regRetry = 45,
            iceEnabled = true,
            turnServer = "turn.example:3478",
            natTraversal = "ICE",
            ipVersion = "Dual",
            localSipPort = 5062,
            rtpPortStart = 5000,
            rtpPortEnd = 5100,
            status = "Registered",
            lastResponseCode = 200
        )
        // v1.1.26: ICE/TURN/SRTP/IP-version are visible form fields
        // now, so the form values win (the screen seeds them from
        // the existing account). Truly hidden fields still preserve.
        val result = AccountFormPolicy.build(
            existing,
            fields(iceEnabled = true, turnServer = "turn.example:3478", ipVersion = "Dual")
        )
        val built = (result as AccountFormPolicy.Result.Success).account
        assertEquals("proxy.example", built.sipProxy)
        assertEquals(45, built.regRetry)
        assertTrue(built.iceEnabled)
        assertEquals("turn.example:3478", built.turnServer)
        assertEquals("turnuser", built.turnUsername)
        assertEquals("turncipher", built.turnPasswordEncrypted)
        assertEquals("Optional", built.srtpMode)
        assertEquals("Dual", built.ipVersion)
        assertEquals(5062, built.localSipPort)
        assertEquals(5000, built.rtpPortStart)
        assertEquals("Registered", built.status)
        assertEquals(1L, built.id)
        // Same construction for Test and Save: building twice with
        // the same fields yields the identical entity.
        val again = (AccountFormPolicy.build(
            existing,
            fields(iceEnabled = true, turnServer = "turn.example:3478", ipVersion = "Dual")
        ) as AccountFormPolicy.Result.Success).account
        assertEquals(built, again)
    }

    @Test
    fun formValidationHonest() {
        assertTrue(AccountFormPolicy.build(null, fields(accountName = ""))
            is AccountFormPolicy.Result.Error)
        assertTrue(AccountFormPolicy.build(null, fields(sipPortText = "abc"))
            is AccountFormPolicy.Result.Error)
        assertTrue(AccountFormPolicy.build(null, fields(sipPortText = "70000"))
            is AccountFormPolicy.Result.Error)
        assertTrue(AccountFormPolicy.build(null, fields(regIntervalText = "30"))
            is AccountFormPolicy.Result.Error)
        assertTrue(AccountFormPolicy.build(null, fields())
            is AccountFormPolicy.Result.Success)
    }
}
