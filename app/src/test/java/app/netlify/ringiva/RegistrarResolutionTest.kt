package app.netlify.ringiva

import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.sip.SipRegistrar
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.17): the registration-timeout recurrence. Before the fix,
 * `addAccount` registered to `sipDomain`-first while `testRegistration`
 * resolved `sipServer`-first, so a row whose fields had drifted apart sent
 * REGISTER to a stale host that never answered (SIP code 0 / 408) while
 * the test dialog displayed the other host. Clearing app data and
 * re-entering the account rewrote both fields consistently, which is why
 * the incident cleared up — and why it could come back. These tests pin
 * the single resolver: registration, the test dialog and outgoing calls
 * now agree on one host, the port comes from the UI-written `sipPort`,
 * and normalisation repairs drifted rows.
 */
class RegistrarResolutionTest {

    private fun account(
        domain: String = "",
        server: String = "",
        registrar: String = "",
        sipPort: Int = 5060,
        localSipPort: Int = 5060,
        outboundProxy: String = "",
        transport: String = "UDP",
        username: String = "3365980907"
    ) = SipAccountEntity(
        accountName = "Test",
        sipUsername = username,
        authUsername = "",
        passwordEncrypted = "",
        sipDomain = domain,
        registrar = registrar,
        sipServer = server,
        outboundProxy = outboundProxy,
        sipPort = sipPort,
        localSipPort = localSipPort,
        transport = transport
    )

    @Test
    fun incidentRow_serverWinsOverStaleDomain() {
        // The incident: the domain went stale, the server held the real host.
        val acc = account(domain = "stale.example.com", server = "10.22.254.2")
        assertEquals("10.22.254.2", SipRegistrar.resolveRegistrarHost(acc))
        assertEquals("sip:10.22.254.2", SipRegistrar.registrarUri(acc))
    }

    @Test
    fun blankServerInheritsDomain() {
        val acc = account(domain = "10.22.254.2", server = "")
        assertEquals("10.22.254.2", SipRegistrar.resolveRegistrarHost(acc))
        val fixed = SipRegistrar.normalised(acc)
        assertEquals("10.22.254.2", fixed.sipServer)
        assertEquals("10.22.254.2", fixed.sipDomain)
    }

    @Test
    fun registrarFallbackWhenBothBlank() {
        val acc = account(registrar = "pbx.example.com")
        assertEquals("pbx.example.com", SipRegistrar.resolveRegistrarHost(acc))
    }

    @Test
    fun cleanHostStripsSchemeAndPort() {
        assertEquals("10.22.254.2", SipRegistrar.cleanHost("sip:10.22.254.2:5060"))
        assertEquals("sip.example.com", SipRegistrar.cleanHost("sips:sip.example.com:5061"))
        assertEquals("10.22.254.2", SipRegistrar.cleanHost("  10.22.254.2  "))
    }

    @Test
    fun registrarUriUsesUiWrittenPortNotLocalSipPort() {
        // The UI "Port" field writes sipPort; the engine used to read
        // localSipPort instead, so the UI port was silently ignored.
        val acc = account(domain = "sip.example.com", sipPort = 5080, localSipPort = 5060)
        assertEquals("sip:sip.example.com:5080", SipRegistrar.registrarUri(acc))
        val fixed = SipRegistrar.normalised(acc)
        assertEquals(5080, fixed.localSipPort)
    }

    @Test
    fun defaultPortOmitsSuffixAndTransportSuffixApplies() {
        assertEquals("sip:10.22.254.2", SipRegistrar.registrarUri(account(server = "10.22.254.2")))
        assertEquals(
            "sip:10.22.254.2;transport=tcp",
            SipRegistrar.registrarUri(account(server = "10.22.254.2", transport = "TCP"))
        )
    }

    @Test
    fun normalisationRepairsOutOfRangePorts() {
        assertEquals(5060, SipRegistrar.normalised(account(domain = "10.22.254.2", sipPort = 0)).sipPort)
        assertEquals(5060, SipRegistrar.normalised(account(domain = "10.22.254.2", sipPort = 70000)).sipPort)
        assertEquals(5060, SipRegistrar.normalised(account(domain = "10.22.254.2", sipPort = -1)).sipPort)
    }

    @Test
    fun normalisationClearsStaleProxyWhenUiProvidesNone() {
        val acc = account(domain = "10.22.254.2", outboundProxy = "dead.proxy.example:5060")
        assertEquals("", SipRegistrar.normalised(acc, proxyFromUi = "").outboundProxy)
        // And keeps an explicitly provided proxy.
        assertEquals(
            "proxy.example:5060",
            SipRegistrar.normalised(acc, proxyFromUi = "proxy.example:5060").outboundProxy
        )
        // Boot load (proxyFromUi null) leaves the stored proxy untouched.
        assertEquals(
            "dead.proxy.example:5060",
            SipRegistrar.normalised(acc, proxyFromUi = null).outboundProxy
        )
    }

    @Test
    fun validationProblemFlagsUnusableRows() {
        assertNotNull(SipRegistrar.validationProblem(account()))
        assertNotNull(SipRegistrar.validationProblem(account(domain = "10.22.254.2", username = "")))
        assertNull(SipRegistrar.validationProblem(account(domain = "10.22.254.2")))
    }

    @Test
    fun bothPathsAgreeOnOneHost() {
        // For every row shape, the host registration uses and the host the
        // test resolves are the same value — the single resolver.
        val rows = listOf(
            account(domain = "stale.example.com", server = "10.22.254.2"),
            account(domain = "10.22.254.2", server = ""),
            account(domain = "", server = "sip:10.22.254.2:5060"),
            account(registrar = "pbx.example.com")
        )
        for (row in rows) {
            val host = SipRegistrar.resolveRegistrarHost(row)
            assertTrue(host.isNotBlank())
            assertTrue(SipRegistrar.registrarUri(row).contains(host))
        }
    }
}
