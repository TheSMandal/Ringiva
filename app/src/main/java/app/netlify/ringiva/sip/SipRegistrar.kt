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

    /**
     * The bare registrar host from a stored field (FIX 1.1.23: DialDuo
     * 5363a0d sanitisation rules). Strips a `sip:`/`sips:` scheme,
     * userinfo (`user@`), `;params`, `?query`, `/path`, all whitespace
     * and any `:port` suffix. Bracket-aware: an IPv6 literal keeps its
     * brackets (`[64:ff9b::1]:5060` → `[64:ff9b::1]`; the old code
     * destroyed it to `[64`), and a bare IPv6 literal is bracketed so
     * URI building stays valid. The embedded port is still dropped —
     * Ringiva's port truth is the UI-written `sipPort` (FIX 1.1.17),
     * never a port smuggled inside the host field. Output for a normal
     * stored row (plain host or IPv4) is byte-identical to before.
     */
    fun cleanHost(raw: String): String {
        var h = raw.trim()
        if (h.startsWith("sip:", ignoreCase = true)) h = h.substring(4)
        if (h.startsWith("sips:", ignoreCase = true)) h = h.substring(5)
        // Userinfo: "user@host" → "host" (last '@' wins).
        val at = h.lastIndexOf('@')
        if (at >= 0) h = h.substring(at + 1)
        // No whitespace anywhere inside a host.
        h = h.filterNot { it.isWhitespace() }
        if (h.startsWith("[")) {
            // Bracketed IPv6 literal, maybe with :port / params after.
            val close = h.indexOf(']')
            if (close > 0) return h.substring(0, close + 1)
            return h
        }
        // Strip params/query/path, then any :port suffix.
        h = h.substringBefore(";").substringBefore("?").substringBefore("/")
        val colons = h.count { it == ':' }
        if (colons >= 2) {
            // Bare IPv6 literal (host:port has exactly one colon).
            return "[$h]"
        }
        return h.substringBefore(":")
    }

    /**
     * Sanitised outbound-proxy host (FIX 1.1.23, DialDuo 5363a0d):
     * strips scheme, userinfo and whitespace; keeps an embedded port
     * and any `;lr` / `;transport=` params the user wrote.
     */
    fun sanitizeProxyHost(raw: String): String {
        var p = raw.trim()
        if (p.startsWith("sip:", ignoreCase = true)) p = p.substring(4)
        if (p.startsWith("sips:", ignoreCase = true)) p = p.substring(5)
        val at = p.lastIndexOf('@')
        if (at >= 0) p = p.substring(at + 1)
        return p.filterNot { it.isWhitespace() }
    }

    /**
     * Full outbound-proxy URI for [account], or null when no proxy is
     * configured. Never duplicates a `;transport=` the user already
     * wrote (the old builder could emit it twice). Output for a normal
     * stored proxy is byte-identical to before.
     */
    fun proxyUri(account: SipAccountEntity): String? {
        val proxy = sanitizeProxyHost(account.outboundProxy)
        if (proxy.isBlank()) return null
        // FIX (1.1.25, R-10): the proxy URI always carries the
        // account's transport — the old builder returned early when
        // ";lr" was present, so a TLS/TCP proxy could be contacted
        // over plaintext UDP. A user-written ;transport= that
        // disagrees with the account transport is replaced, never
        // duplicated and never allowed to downgrade TLS.
        val transport = account.transport.uppercase()
        val suffix = when (transport) {
            "TCP" -> ";transport=tcp"
            "TLS" -> ";transport=tls"
            else -> ""
        }
        var body = proxy.replace(Regex(";lr(?=;|$)", RegexOption.IGNORE_CASE), "")
        val existing = Regex(";transport=[^;]*", RegexOption.IGNORE_CASE).find(body)
        body = when {
            existing != null && suffix.isNotEmpty() ->
                body.replace(existing.value, suffix)
            existing != null -> body
            else -> body + suffix
        }
        val scheme = if (transport == "TLS") "sips" else "sip"
        return "$scheme:$body;lr"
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

    /**
     * Full registrar URI used for REGISTER and shown in the test
     * dialog. FIX (1.1.25, R-10): a TLS account registers to a
     * `sips:` URI on port 5061 by default (the old builder emitted
     * `sip:host;transport=tls` with the 5060 default omitted, so TLS
     * REGISTERs went to the plaintext port). An explicitly written
     * non-default port is kept as written.
     */
    fun registrarUri(account: SipAccountEntity): String {
        val host = resolveRegistrarHost(account)
        if (host.isBlank()) return ""
        val transport = account.transport.uppercase()
        val writtenPort = registrarPort(account)
        return when (transport) {
            "TLS" -> {
                val port = if (writtenPort == 5060) 5061 else writtenPort
                "sips:$host:$port;transport=tls"
            }
            "TCP" ->
                if (writtenPort != 5060) "sip:$host:$writtenPort;transport=tcp"
                else "sip:$host;transport=tcp"
            else ->
                if (writtenPort != 5060) "sip:$host:$writtenPort" else "sip:$host"
        }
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
