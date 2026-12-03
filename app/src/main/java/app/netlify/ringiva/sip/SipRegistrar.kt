package app.netlify.ringiva.sip

import app.netlify.ringiva.data.entity.SipAccountEntity

/**
 * Single source of truth for "which host:port does this account register
 * to?" (FIX 1.1.17).
 *
 * Before this fix, `addAccount` registered to `sipDomain`-first while
 * `testRegistration` resolved `sipServer`-first (and outgoing calls used
 * `sipDomain`-first again). A stored row whose two fields had drifted apart
 * therefore sent REGISTER to a stale host that never answered — SIP code 0 /
 * 408 "Request Timeout" — while the test dialog displayed the *other* host
 * (10.22.254.2) as if the server itself were at fault. Clearing the app's
 * data and re-entering the account rewrote both fields consistently, which
 * is why the incident cleared up and why it could come back.
 *
 * Every path that needs the account's host now goes through this object, so
 * registration, the test dialog and outgoing calls can never disagree
 * again. Pure Kotlin, no Android / PJSIP dependency, so it is unit-testable
 * on the JVM (see RegistrarResolutionTest).
 */
object SipRegistrar {

    /** Strip a `sip:`/`sips:` scheme and any `:port` / path suffix. */
    fun cleanHost(raw: String): String {
        var h = raw.trim()
        if (h.startsWith("sip:", ignoreCase = true)) h = h.substring(4)
        if (h.startsWith("sips:", ignoreCase = true)) h = h.substring(5)
        h = h.substringBefore(":").substringBefore("/").trim()
        return h
    }

    /**
     * The one registrar host for [account]: `sipServer` wins when present,
     * else `sipDomain`, else the legacy `registrar` field. A row whose
     * domain and server differ is NOT rewritten here — a split domain /
     * registrar is a legitimate SIP setup — but the choice is now made in
     * exactly one place, so no path can pick the other value.
     */
    fun resolveRegistrarHost(account: SipAccountEntity): String {
        if (account.sipServer.isNotBlank()) return cleanHost(account.sipServer)
        if (account.sipDomain.isNotBlank()) return cleanHost(account.sipDomain)
        return cleanHost(account.registrar)
    }

    /** The UI-written port, repaired to the 5060 default when out of range. */
    fun registrarPort(account: SipAccountEntity): Int {
        val p = account.sipPort
        return if (p in 1..65535) p else 5060
    }

    /** Full registrar URI used for REGISTER and shown in the test dialog. */
    fun registrarUri(account: SipAccountEntity): String {
        val host = resolveRegistrarHost(account)
        if (host.isBlank()) return ""
        val port = registrarPort(account)
        val suffix = when (account.transport.uppercase()) {
            "TCP" -> ";transport=tcp"
            "TLS" -> ";transport=tls"
            else -> ""
        }
        return if (port != 5060) "sip:$host:$port$suffix" else "sip:$host$suffix"
    }

    /** Human-readable reason the row cannot be registered, or null if usable. */
    fun validationProblem(account: SipAccountEntity): String? {
        if (resolveRegistrarHost(account).isBlank()) {
            return "SIP server is empty — edit the account and re-enter the server"
        }
        if (account.sipUsername.isBlank()) {
            return "SIP username is empty — edit the account and re-enter it"
        }
        return null
    }

    /**
     * Collapse a stored row into a consistent state. Fills a blank
     * `sipServer` from the domain (and vice versa), repairs an out-of-range
     * port to 5060, and syncs `localSipPort` from the UI-written `sipPort`
     * (the engine never reads `localSipPort` for registration any more).
     * When [proxyFromUi] is supplied (the save path) it replaces the stored
     * outbound proxy — an empty value clears a stale proxy that the UI never
     * showed and could never be edited away. When it is null (boot load)
     * the stored proxy is left untouched.
     */
    fun normalised(account: SipAccountEntity, proxyFromUi: String? = null): SipAccountEntity {
        val host = resolveRegistrarHost(account)
        val port = registrarPort(account)
        var out = account
        if (out.sipServer.isBlank() && host.isNotBlank()) out = out.copy(sipServer = host)
        if (out.sipDomain.isBlank() && host.isNotBlank()) out = out.copy(sipDomain = host)
        if (out.sipPort != port) out = out.copy(sipPort = port)
        if (out.localSipPort != port) out = out.copy(localSipPort = port)
        if (proxyFromUi != null) out = out.copy(outboundProxy = proxyFromUi.trim())
        return out
    }
}
