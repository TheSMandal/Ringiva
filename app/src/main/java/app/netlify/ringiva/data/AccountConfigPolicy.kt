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
 *  - Outbound Caller ID: NOT sent. pjsua2 has no per-account CLI /
 *    P-Asserted-Identity field, and substituting the CLI for the
 *    identity user would break registration/auth on providers where
 *    username != CLI (and would be identity spoofing where it is not
 *    assigned). Stored value is preserved; it is never silently
 *    turned into a different identity. Recorded choice, v1.1.25.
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
 *  - DNS SRV: no per-account field either; UaConfig.nameserver is
 *    endpoint-global and SRV resolution is a resolver property.
 *    Reported via [EffectiveAccountConfig.dnsSrvRequested] for the
 *    engine stream; not faked per account.
 *  - STUN: diagnostics-only by decision. Signalling STUN stays
 *    DISABLED (CGNAT: a STUN-derived public address in Via/Contact
 *    can make a private SBC fail to route the 401 back — v1.1.17
 *    DialDuo parity). The stored stunServer is used by the SIP
 *    Diagnostics STUN test only, never by registration.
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
        /** Always true: STUN never reaches signalling (see class doc). */
        val stunDiagnosticsOnly: Boolean = true,
        /** Always false: CLI is never substituted into the identity. */
        val callerIdSent: Boolean = false
    )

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
            dnsSrvRequested = account.dnsSrv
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
        val userAgent: String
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
                userAgent = fields.userAgent.trim()
            )
        )
    }
}
