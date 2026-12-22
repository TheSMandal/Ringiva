package app.netlify.ringiva.data

import app.netlify.ringiva.data.entity.SipAccountEntity

/**
 * Account Advanced-settings mapping (v1.1.25, audit R-13 + M-39).
 * Pure Kotlin, no Android imports: unit-tested on the JVM. The SIP
 * engine (SipEngine.addAccount) must build its PJSIP AccountConfig
 * from [EffectiveAccountConfig] instead of the old hard-coded values
 * (timeout 180 / retry 30 / refresh 90 / UDP keep-alive 15 s / bare
 * idUri / endpoint-only UA), so the settings the user saved are the
 * settings that actually register.
 *
 * What pjsua2 in this build can and cannot do (verified against
 * app/libs/pjsua2-classes.jar field lists):
 *  - Registration expiry: AccountRegConfig.timeoutSec — wired here,
 *    clamped. Untouched accounts stored 3600 (the form default), so
 *    they now request what the form always showed instead of the
 *    hidden 180; the server-granted expiry still governs refresh,
 *    and keep-alive (default ON) maintains the NAT binding.
 *  - Keep-alive: AccountNatConfig.udpKaIntervalSec — 15 s when ON
 *    (today's behaviour), 0 when OFF. This is the PJSIP UDP
 *    keep-alive packet, not SIP OPTIONS; the settings label is a
 *    UI-stream wording fix.
 *  - Display name: quoted display part of AccountConfig.idUri —
 *    wired here, escaped.
 *  - Outbound Caller ID (v1.1.26): sent as P-Asserted-Identity +
 *    Remote-Party-ID headers (regConfig.headers on REGISTER,
 *    CallOpParam txOption on INVITE) when set and sanitised. The
 *    identity user is never substituted — registration/auth keep
 *    the real username; providers that honour PAI/RPID present the
 *    CLI, others ignore the headers. Empty CLI = no headers,
 *    exactly the previous behaviour.
 *  - User-Agent: UaConfig.userAgent is endpoint-global in pjsua2 —
 *    there is no per-account UA field. [endpointUserAgent] picks the
 *    default enabled account's UA for the endpoint; changing it
 *    needs an endpoint restart (engine stream).
 *  - rport: no per-account or transport field exists in this
 *    pjsua2 build (TransportConfig has no rport member). The engine
 *    already sets viaRewriteUse = 1, which is the received/rport
 *    handling that matters for Alliance. The toggle is reported
 *    via [EffectiveAccountConfig.rportRequested] but cannot be
 *    applied per account — recorded, not faked.
 *  - DNS SRV (v1.1.26): resolved app-side by SipDnsResolver
 *    (RFC 3263) when [EffectiveAccountConfig.dnsSrvRequested] and
 *    the written port is the transport default; the SRV target is
 *    routed via a loose-route proxy URI, registrar URI unchanged.
 *    No SRV record = plain host:port, exactly as before.
 *  - STUN: signalling STUN stays DISABLED (CGNAT: a STUN-derived
 *    public address in Via/Contact can make a private SBC fail to
 *    route the 401 back — v1.1.17 DialDuo parity). The stored
 *    stunServer feeds SIP Diagnostics and, only when the account
 *    explicitly enables ICE, the endpoint STUN list at next engine
 *    start (opt-in; the proven libInit probe stall is never paid
 *    by accounts that did not ask for ICE).
 *  - SRTP (v1.1.26): libsrtp is compiled into libpjsua2.so
 *    (verified symbols); [EffectiveAccountConfig.srtpMode] maps to
 *    AccountMediaConfig.srtpUse. Default Off = previous behaviour.
 *  - IP version (v1.1.26): [EffectiveAccountConfig.ipVersion]
 *    selects the transport family (IPv4 default = previous
 *    behaviour; IPv6/Dual opt-in, NAT64 detection can still rescue
 *    an IPv4 account on a NAT64-only link).
 */
object AccountConfigPolicy {

    const val DEFAULT_TIMEOUT_SEC = 180 // old engine hard-code, unset fallback
    const val MIN_TIMEOUT_SEC = 60
    const val MAX_TIMEOUT_SEC = 7200
    const val KEEP_ALIVE_INTERVAL_SEC = 15L // today's behaviour when ON

    data class EffectiveAccountConfig(
        val timeoutSec: Int,
        val retryIntervalSec: Int,
        val firstRetryIntervalSec: Int,
        val delayBeforeRefreshSec: Int,
        val udpKeepAliveIntervalSec: Long,
        val idUri: String,
        val displayName: String,
        val userAgent: String,
        val rportRequested: Boolean,
        val dnsSrvRequested: Boolean,
        /** Sanitised CLI for PAI/RPID headers; blank = send none. */
        val callerId: String = "",
        /** "Off" / "Optional" / "Mandatory" (normalised). */
        val srtpMode: String = "Off",
        /** "IPv4" / "IPv6" / "Dual" (normalised). */
        val ipVersion: String = "IPv4",
        /** True when the account explicitly opted into ICE. */
        val iceEnabled: Boolean = false,
        /** Stored STUN server (diagnostics + opt-in ICE endpoint list). */
        val stunServer: String = ""
    )

    /** Normalised SRTP mode; anything unknown is Off (safe default). */
    fun normalizeSrtpMode(raw: String): String =
        when (raw.trim().lowercase()) {
            "optional" -> "Optional"
            "mandatory" -> "Mandatory"
            else -> "Off"
        }

    /** Normalised IP version; anything unknown is IPv4 (today). */
    fun normalizeIpVersion(raw: String): String {
        val v = raw.trim().uppercase()
        return when {
            v == "IPV6" -> "IPv6"
            v.startsWith("DUAL") -> "Dual"
            else -> "IPv4"
        }
    }

    /**
     * CLI safe for a P-Asserted-Identity header value: digits, +,
     * *, # and SIP user-part punctuation only, length capped.
     * Anything else (spaces, quotes, angle brackets, controls) is
     * stripped so the header can never break SIP framing.
     */
    fun sanitizeCallerId(raw: String): String {
        val cleaned = raw.trim()
            .filter { it.isDigit() || it in "+*#" }
            .take(64)
        // A bare "+" or punctuation-only value is not a CLI.
        return if (cleaned.any { it.isDigit() }) cleaned else ""
    }

    fun effective(
        account: SipAccountEntity,
        registrarHost: String,
        appVersion: String
    ): EffectiveAccountConfig {
        val expiryRaw = when {
            account.regExpiry > 0 -> account.regExpiry
            account.regInterval > 0 -> account.regInterval
            else -> DEFAULT_TIMEOUT_SEC
        }
        val timeoutSec = expiryRaw.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC)
        // Refresh halfway to expiry for short expiries (180 -> 90,
        // exactly the old hard-code), capped for long ones.
        val delayBeforeRefreshSec =
            (timeoutSec / 2).coerceIn(30, 300)
        val retryIntervalSec =
            if (account.regRetry in 5..300) account.regRetry else 30

        val username = sanitizeUriPart(account.sipUsername)
        val host = sanitizeUriPart(registrarHost)
            .ifBlank { sanitizeUriPart(account.sipDomain) }
        val displayName = sanitizeDisplayName(account.displayName)
        val idUri = if (displayName.isNotBlank()) {
            "\"${escapeDisplayName(displayName)}\" <sip:$username@$host>"
        } else {
            "sip:$username@$host"
        }

        return EffectiveAccountConfig(
            timeoutSec = timeoutSec,
            retryIntervalSec = retryIntervalSec,
            firstRetryIntervalSec = 15,
            delayBeforeRefreshSec = delayBeforeRefreshSec,
            udpKeepAliveIntervalSec =
                if (account.keepAlive) KEEP_ALIVE_INTERVAL_SEC else 0L,
            idUri = idUri,
            displayName = displayName,
            userAgent = effectiveUserAgent(account.userAgent, appVersion),
            rportRequested = account.rport,
            dnsSrvRequested = account.dnsSrv,
            callerId = sanitizeCallerId(account.callerId),
            srtpMode = normalizeSrtpMode(account.srtpMode),
            ipVersion = normalizeIpVersion(account.ipVersion),
            iceEnabled = account.iceEnabled,
            stunServer = account.stunServer.trim()
        )
    }

    /**
     * The account's User-Agent, or the current app UA when the stored
     * value is blank or a stale built-in default ("Ringiva/1.0 …",
     * "Ringiva/2.0 …" — audit m-18). A genuinely custom UA is kept,
     * with control characters stripped and length capped so it can
     * never break SIP header framing.
     */
    fun effectiveUserAgent(stored: String, appVersion: String): String {
        val cleaned = stored.filter { it.code >= 0x20 && it.code != 0x7F }
            .trim().take(128)
        val isStaleBuiltin = cleaned.isBlank() ||
            cleaned.startsWith("Ringiva/1.0") ||
            cleaned.startsWith("Ringiva/2.0")
        return if (isStaleBuiltin) {
            "Ringiva/$appVersion (Android; Kotlin)"
        } else {
            cleaned
        }
    }

    /**
     * Endpoint-global UA (pjsua2 UaConfig): the default enabled
     * account wins, then the first enabled account, then the default
     * account, else the plain app UA.
     */
    fun endpointUserAgent(
        accounts: List<SipAccountEntity>,
        appVersion: String
    ): String {
        val chosen = accounts.firstOrNull { it.isDefault && it.isEnabled }
            ?: accounts.firstOrNull { it.isEnabled }
            ?: accounts.firstOrNull { it.isDefault }
            ?: accounts.firstOrNull()
        return if (chosen == null) {
            "Ringiva/$appVersion (Android; Kotlin)"
        } else {
            effectiveUserAgent(chosen.userAgent, appVersion)
        }
    }

    /** Display name with header-breaking characters removed. */
    fun sanitizeDisplayName(raw: String): String =
        raw.filter { it.code >= 0x20 && it.code != 0x7F && it != '<' && it != '>' }
            .trim().take(64)

    private fun escapeDisplayName(name: String): String =
        name.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun sanitizeUriPart(raw: String): String =
        raw.trim().filter {
            it.code > 0x20 && it.code != 0x7F &&
                it != '<' && it != '>' && it != '"' && it != ';'
        }
}

/**
 * Account form -> entity construction (v1.1.25, audit M-39). One
 * builder for BOTH Save and Test Registration, so Test can never
 * pass/fail differently from the saved account, and editing an
 * account preserves every hidden field (sipProxy, regRetry,
 * sipOutbound, ICE/TURN, NAT traversal, IP version, local/RTP
 * ports, runtime status) instead of resetting them to defaults.
 * Validation is honest: a bad port/expiry is an error in the app's
 * existing wording style, never a silent fallback to 5060/3600.
 * The account screen (UI stream) must build through here.
 */
object AccountFormPolicy {

    data class FormFields(
        val accountName: String,
        val sipUsername: String,
        val authUsername: String,
        val passwordEncrypted: String,
        val sipDomain: String,
        val registrar: String,
        val sipServer: String,
        val outboundProxy: String,
        val sipPortText: String,
        val displayName: String,
        val callerId: String,
        val transport: String,
        val isDefault: Boolean,
        val isEnabled: Boolean,
        val regIntervalText: String,
        val stunServer: String,
        val rport: Boolean,
        val keepAlive: Boolean,
        val dnsSrv: Boolean,
        val userAgent: String,
        // v1.1.26 (M-18): media/NAT fields, now visible in Advanced.
        val iceEnabled: Boolean = false,
        val turnServer: String = "",
        val turnUsername: String = "",
        val turnPasswordEncrypted: String = "",
        val srtpMode: String = "Off",
        val ipVersion: String = "IPv4"
    )

    sealed class Result {
        data class Success(val account: SipAccountEntity) : Result()
        data class Error(val message: String) : Result()
    }

    fun build(existing: SipAccountEntity?, fields: FormFields): Result {
        if (fields.accountName.isBlank()) {
            return Result.Error("Account name is required")
        }
        if (fields.sipUsername.isBlank()) {
            return Result.Error("SIP username is required")
        }
        if (fields.sipDomain.isBlank()) {
            return Result.Error("SIP domain is required")
        }
        if (fields.passwordEncrypted.isBlank()) {
            return Result.Error("Password is required")
        }
        val port = fields.sipPortText.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            return Result.Error("SIP port must be between 1 and 65535")
        }
        val regInterval = fields.regIntervalText.trim().toIntOrNull()
        if (regInterval == null ||
            regInterval !in AccountConfigPolicy.MIN_TIMEOUT_SEC..AccountConfigPolicy.MAX_TIMEOUT_SEC
        ) {
            return Result.Error(
                "Registration expiry must be between " +
                    "${AccountConfigPolicy.MIN_TIMEOUT_SEC} and " +
                    "${AccountConfigPolicy.MAX_TIMEOUT_SEC} seconds"
            )
        }
        val transport = fields.transport.trim().uppercase()
            .takeIf { it in setOf("UDP", "TCP", "TLS") } ?: "UDP"

        val base = existing ?: SipAccountEntity(
            accountName = "",
            sipUsername = "",
            authUsername = "",
            passwordEncrypted = "",
            sipDomain = ""
        )
        return Result.Success(
            base.copy(
                // id and every hidden field ride along from `base`.
                accountName = fields.accountName.trim(),
                sipUsername = fields.sipUsername.trim(),
                authUsername = fields.authUsername.trim()
                    .ifBlank { fields.sipUsername.trim() },
                passwordEncrypted = fields.passwordEncrypted,
                sipDomain = fields.sipDomain.trim(),
                registrar = fields.registrar.trim()
                    .ifBlank { fields.sipDomain.trim() },
                sipServer = fields.sipServer.trim()
                    .ifBlank { fields.sipDomain.trim() },
                outboundProxy = fields.outboundProxy.trim(),
                sipPort = port,
                displayName = fields.displayName.trim(),
                callerId = fields.callerId.trim(),
                transport = transport,
                isDefault = fields.isDefault,
                isEnabled = fields.isEnabled,
                regInterval = regInterval,
                regExpiry = regInterval,
                stunServer = fields.stunServer.trim(),
                rport = fields.rport,
                keepAlive = fields.keepAlive,
                dnsSrv = fields.dnsSrv,
                userAgent = fields.userAgent.trim(),
                iceEnabled = fields.iceEnabled,
                turnServer = fields.turnServer.trim(),
                turnUsername = fields.turnUsername.trim(),
                turnPasswordEncrypted = fields.turnPasswordEncrypted,
                srtpMode = AccountConfigPolicy.normalizeSrtpMode(fields.srtpMode),
                ipVersion = AccountConfigPolicy.normalizeIpVersion(fields.ipVersion)
            )
        )
    }
}
