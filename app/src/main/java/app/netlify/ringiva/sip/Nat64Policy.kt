package app.netlify.ringiva.sip

/**
 * NAT64 / 464XLAT / IPv6 decision logic (v1.1.26, hardened v1.1.27).
 *
 * Adapted from DialDuo by Nazim U. Naeem (GPL-3.0),
 * SipRegistrationPolicy NAT64 section (upstream commits 10290358 +
 * 1cfa1dcf, 2026-12-21), narrowed to Ringiva's registration path:
 *  - viaRewriteUse is disabled ONLY when the account actually runs
 *    on an IPv6 transport over a NAT64/CLAT link. An IPv4 account
 *    on a PREF64/CLAT link keeps viaRewriteUse = 1, exactly the
 *    pre-v1.1.26 behaviour (audit finding 9: flipping it off for
 *    IPv4 accounts can break incoming routing behind NAT).
 *  - contactRewriteUse stays 1 (DialDuo sets 0 for a PJSIP 2.5.0
 *    acc_check_nat_addr SIGABRT; Ringiva's rebuilt 2.5.5 library is
 *    phone-proven with contact rewrite on Alliance NAT, and turning
 *    it off risks incoming-call routing — recorded divergence).
 * Pure Kotlin, no Android/PJSIP dependency: unit-tested on the JVM.
 */
object Nat64Policy {

    /**
     * Strict dotted-quad check (v1.1.27): four decimal octets
     * 0–255, no leading zeros (except "0" itself — "010.0.0.1" is
     * octal-ambiguous in some parsers and must never be treated as
     * a literal here), no signs, spaces or trailing dot.
     */
    fun isIpv4Literal(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        if (clean.isEmpty()) return false
        val parts = clean.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 &&
                part.all { it.isDigit() } &&
                (part.length == 1 || part[0] != '0') &&
                (part.toIntOrNull()?.let { it in 0..255 } == true)
        }
    }

    /**
     * Strict IPv6 literal check (v1.1.27). The old check accepted
     * any string of hex digits, colons and dots with two colons
     * ("1:2:3", ":::...", "abcd:efgh::" shapes, embedded garbage),
     * which then flowed into proxy URIs. Now the address must
     * actually parse: at most one "::", 1–4 hex digits per group,
     * exactly 8 groups after expansion, an optional trailing
     * embedded IPv4 (counting as two groups), and an optional
     * "%zone" suffix. Brackets are tolerated.
     */
    fun isIpv6Literal(host: String): Boolean {
        var clean = host.trim()
        if (clean.startsWith("[") && clean.endsWith("]") && clean.length >= 2) {
            clean = clean.substring(1, clean.length - 1)
        } else if (clean.contains('[') || clean.contains(']')) {
            return false
        }
        if (clean.isEmpty() || clean.any { it.isWhitespace() }) return false
        // Optional zone id ("fe80::1%wlan0"): non-empty, no separators.
        val zoneSplit = clean.split('%')
        if (zoneSplit.size > 2) return false
        if (zoneSplit.size == 2 &&
            (zoneSplit[1].isEmpty() || zoneSplit[1].any { it in ":[]/;@?#" })
        ) {
            return false
        }
        return expandIpv6Hextets(zoneSplit[0]) != null
    }

    fun isIpAddressLiteral(host: String): Boolean =
        isIpv4Literal(host) || isIpv6Literal(host)

    /**
     * Expand an IPv6 literal to its eight hextet values, or null
     * when it does not parse. Handles "::" compression (once),
     * leading zeros and a trailing embedded IPv4 address.
     */
    internal fun expandIpv6Hextets(ipv6: String): List<Int>? {
        val clean = ipv6.trim().substringBefore('%')
        if (clean.isEmpty() || !clean.contains(':')) return null
        if (clean.contains(":::")) return null
        val halves = clean.split("::")
        if (halves.size > 2) return null
        val compressed = halves.size == 2

        fun parseSide(side: String): List<Int>? {
            if (side.isEmpty()) return emptyList()
            if (side.startsWith(":") || side.endsWith(":")) return null
            val groups = side.split(':')
            val out = mutableListOf<Int>()
            for ((index, group) in groups.withIndex()) {
                if (group.contains('.')) {
                    // Embedded IPv4 is only legal as the last group.
                    if (index != groups.lastIndex) return null
                    if (!isIpv4Literal(group)) return null
                    val octets = group.split('.').map { it.toInt() }
                    out.add((octets[0] shl 8) or octets[1])
                    out.add((octets[2] shl 8) or octets[3])
                } else {
                    if (group.isEmpty() || group.length > 4) return null
                    if (!group.all {
                            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
                        }
                    ) {
                        return null
                    }
                    out.add(group.toInt(16))
                }
            }
            return out
        }

        val left = parseSide(halves[0]) ?: return null
        val right = if (compressed) parseSide(halves[1]) ?: return null else emptyList()
        val total = left.size + right.size
        return when {
            compressed && total < 8 -> left + List(8 - total) { 0 } + right
            !compressed && total == 8 -> left
            else -> null
        }
    }

    /**
     * Strict DNS hostname check for values that will be
     * interpolated into a SIP URI (SRV targets, STUN servers):
     * LDH labels of 1–63 chars, total ≤ 253, no leading/trailing
     * hyphen or dot, no empty labels, and none of the URI-breaking
     * characters (`; @ / ? # [ ] :` whitespace, controls). A
     * single trailing dot (FQDN form) is tolerated by callers
     * trimming it first; here it is rejected so the stored form is
     * always canonical. All-numeric final labels are rejected
     * (that shape is a malformed IPv4 address, not a hostname).
     * Underscore labels are only allowed when
     * [allowUnderscoreLabels] (SRV query names like _sip._udp).
     */
    fun isValidDnsHostname(host: String, allowUnderscoreLabels: Boolean = false): Boolean {
        val clean = host.trim()
        if (clean.isEmpty() || clean.length > 253) return false
        if (clean != host) return false
        if (clean.startsWith(".") || clean.endsWith(".")) return false
        if (clean.any { it.code < 0x21 || it.code == 0x7F }) return false
        val labels = clean.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 }) return false
        for (label in labels) {
            if (label.startsWith("-") || label.endsWith("-")) return false
            val body = if (allowUnderscoreLabels) label.removePrefix("_") else label
            if (body.isEmpty()) return false
            if (!body.all {
                    it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-'
                }
            ) {
                return false
            }
        }
        // "999.1.1.1" / "sip.123" shapes are not hostnames.
        if (labels.last().all { it.isDigit() }) return false
        return true
    }

    /**
     * RFC 7335 IPv4 service-continuity addresses (192.0.0.0/29), used
     * locally by Android 464XLAT (clatd) on IPv6-only cellular
     * networks (commonly 192.0.0.2 or 192.0.0.4).
     */
    fun isClatIpv4Address(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        if (!isIpv4Literal(clean)) return false
        val octets = clean.split('.').mapNotNull { it.toIntOrNull() }
        return octets.size == 4 &&
            octets[0] == 192 &&
            octets[1] == 0 &&
            octets[2] == 0 &&
            octets[3] in 0..7
    }

    /**
     * True when the active network uses 464XLAT/CLAT, advertises a
     * NAT64 prefix, or has only global IPv6 connectivity without a
     * native IPv4 address.
     */
    fun isNat64OrClatLink(
        linkAddressHosts: Collection<String>,
        hasNat64Prefix: Boolean
    ): Boolean {
        if (hasNat64Prefix) return true
        var hasNativeIpv4 = false
        var hasGlobalIpv6 = false
        for (raw in linkAddressHosts) {
            val clean = raw.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
            if (clean.isEmpty()) continue
            when {
                isClatIpv4Address(clean) -> return true
                isIpv4Literal(clean) -> {
                    if (!clean.startsWith("127.")) hasNativeIpv4 = true
                }
                isIpv6Literal(clean) -> {
                    val expanded = expandIpv6Hextets(clean)
                    val isLoopback = expanded == listOf(0, 0, 0, 0, 0, 0, 0, 1)
                    val isLinkLocal = expanded != null &&
                        (expanded[0] and 0xFFC0) == 0xFE80
                    if (!isLoopback && !isLinkLocal) {
                        hasGlobalIpv6 = true
                    }
                }
            }
        }
        return hasGlobalIpv6 && !hasNativeIpv4
    }

    /**
     * Synthesizes an RFC 6052 IPv6 address from a /96 NAT64 prefix
     * (e.g. 64:ff9b::/96) and an IPv4 literal
     * (103.170.231.10 -> 64:ff9b::67aa:e70a). Null when the prefix is
     * not /96 or either input is invalid — never guess an address.
     *
     * v1.1.27: the prefix must actually parse and its low 32 bits
     * must be zero (a /96 network address). The old code accepted
     * malformed prefixes ("64:ff9b::1/96", unparseable hextets
     * that merely contained colons) and emitted a nonsense proxy
     * URI from them.
     */
    fun synthesizeNat64Ipv6(nat64Prefix: String?, ipv4Address: String): String? {
        val rawPrefix = nat64Prefix?.trim().orEmpty()
        val cleanIpv4 = ipv4Address.trim().removePrefix("[").removeSuffix("]")
        if (rawPrefix.isEmpty() || !isIpv4Literal(cleanIpv4)) return null

        val prefixParts = rawPrefix.split('/')
        if (prefixParts.size == 2) {
            val prefixLen = prefixParts[1].toIntOrNull() ?: return null
            if (prefixLen != 96) return null
        } else if (prefixParts.size > 2) {
            return null
        }

        val prefixHost = prefixParts[0].trim().removePrefix("[").removeSuffix("]")
        if (!isIpv6Literal(prefixHost) || prefixHost.contains('%')) return null
        val expanded = expandIpv6Hextets(prefixHost) ?: return null
        // /96 network address: the low 32 bits (host part) are zero.
        if (expanded[6] != 0 || expanded[7] != 0) return null

        val octets = cleanIpv4.split('.').map { it.toInt() }
        val full = expanded.take(6) + listOf(
            (octets[0] shl 8) or octets[1],
            (octets[2] shl 8) or octets[3]
        )
        return formatIpv6Hextets(full)
    }

    /** Canonical text form: lowercase, longest zero run (≥2) as "::". */
    internal fun formatIpv6Hextets(hextets: List<Int>): String {
        require(hextets.size == 8)
        var bestStart = -1
        var bestLen = 0
        var runStart = -1
        var runLen = 0
        for (i in hextets.indices) {
            if (hextets[i] == 0) {
                if (runStart < 0) runStart = i
                runLen++
                if (runLen > bestLen) {
                    bestLen = runLen
                    bestStart = runStart
                }
            } else {
                runStart = -1
                runLen = 0
            }
        }
        if (bestLen < 2) {
            return hextets.joinToString(":") { it.toString(16) }
        }
        val left = hextets.subList(0, bestStart).joinToString(":") { it.toString(16) }
        val right = hextets.subList(bestStart + bestLen, 8)
            .joinToString(":") { it.toString(16) }
        return "$left::$right"
    }

    private val nat64SipLineRegex = Regex(
        """^(?:Via|v|Contact|m|c=|o=|a=rtcp:)""",
        RegexOption.IGNORE_CASE
    )
    private val ipv6CandidateRegex = Regex(
        """\[([0-9a-fA-F:.]+)]|IN\s+IP6\s+([0-9a-fA-F:.]+)|received=([0-9a-fA-F:.]+)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Extracts a NAT64 IPv6 address from a raw SIP message or SDP body
     * when a carrier NAT64/SIP-ALG middlebox rewrites Via, Contact,
     * c=, o= or a=rtcp: lines to a synthesized IPv6 literal.
     *
     * v1.1.27: comparison is on expanded hextet values, so leading
     * zeros ("0064:ff9b:...") and IPv4-embedded forms
     * ("64:ff9b::192.0.2.1") are detected, while look-alikes that
     * merely share a text prefix ("64:ff9b:1:2:3:4:5:6" is the
     * RFC 8215 local-use /48 and does match; "64:ff9c::1" and a
     * NAT64-looking address in a non-Via/Contact/SDP line do not).
     * The well-known prefix must match in full /96
     * (64:ff9b:0:0:0:0), not just its first hextets.
     */
    fun detectNat64Ipv6Rewrite(rawMessageOrSdp: String?, nat64Prefix: String? = null): String? {
        if (rawMessageOrSdp.isNullOrBlank()) return null
        // Each entry: prefix hextets to match from the start.
        val matchPrefixes = mutableListOf<List<Int>>()
        matchPrefixes.add(listOf(0x64, 0xFF9B, 0, 0, 0, 0)) // 64:ff9b::/96
        matchPrefixes.add(listOf(0x64, 0xFF9B, 1)) // 64:ff9b:1::/48 local-use
        val advertised = nat64Prefix?.trim().orEmpty()
        if (advertised.isNotEmpty()) {
            val host = advertised.substringBefore('/').trim()
                .removePrefix("[").removeSuffix("]")
            val len = advertised.substringAfter('/', "96").toIntOrNull()
            val expanded = if (isIpv6Literal(host)) expandIpv6Hextets(host) else null
            if (expanded != null && len != null && len in 1..128) {
                // Whole-hextet part of the advertised prefix. A
                // non-hextet-aligned length matches on its aligned
                // head only (advertised NAT64 prefixes are /96 in
                // practice, which is hextet-aligned).
                val whole = (len / 16).coerceIn(1, 8)
                matchPrefixes.add(expanded.take(whole))
            }
        }
        val distinctPrefixes = matchPrefixes.distinct()

        for (rawLine in rawMessageOrSdp.lineSequence()) {
            val line = rawLine.trim()
            if (!nat64SipLineRegex.containsMatchIn(line)) continue
            for (match in ipv6CandidateRegex.findAll(line)) {
                val candidate = match.groupValues
                    .drop(1)
                    .firstOrNull { it.isNotBlank() }
                    ?.trim()?.trimEnd('.')
                    ?: continue
                if (!isIpv6Literal(candidate)) continue
                val expanded = expandIpv6Hextets(candidate) ?: continue
                if (distinctPrefixes.any { prefix ->
                        expanded.take(prefix.size) == prefix
                    }
                ) {
                    return candidate
                }
            }
        }
        return null
    }

    /**
     * Whether this registration attempt should use an IPv6 transport.
     * Ringiva's ipVersion account setting is the user's explicit
     * choice and wins first:
     *  - "IPv6": always IPv6.
     *  - "IPv4" (and any unknown/legacy value, consistent with
     *    AccountConfigPolicy.normalizeIpVersion unknown → IPv4):
     *    IPv4, unless the registrar is an IPv6 literal the user
     *    wrote themselves or a NAT64 rewrite was actually detected
     *    on this network (forceNat64Ipv6). A single AAAA-only DNS
     *    snapshot must NOT override the explicit setting
     *    (v1.1.27, audit finding 3) — snapshots can be wrong
     *    (Private DNS, captive or split-horizon answers) and the
     *    old override also disabled the IPv4 fallback.
     *  - "Dual": family follows the target; dual-stack or NAT64
     *    fallback alternates on retries, IPv6-only/literal targets
     *    go IPv6.
     */
    fun shouldPreferIpv6(
        ipVersionSetting: String,
        isIpv6Literal: Boolean,
        isIpv6Only: Boolean,
        isDualStack: Boolean,
        retryAttempt: Int,
        hasNat64Fallback: Boolean = false,
        forceNat64Ipv6: Boolean = false
    ): Boolean {
        val setting = ipVersionSetting.trim().uppercase()
        return when {
            setting == "IPV6" -> true
            setting.startsWith("DUAL") -> {
                if (isIpv6Literal || isIpv6Only || forceNat64Ipv6) {
                    true
                } else if ((isDualStack || hasNat64Fallback) && retryAttempt > 0) {
                    retryAttempt % 2 == 1
                } else {
                    false
                }
            }
            // "IPV4" and anything unknown: explicit/default IPv4.
            else -> isIpv6Literal || forceNat64Ipv6
        }
    }

    /** Media IPv6 follows the signalling transport family. */
    fun shouldEnableMediaIpv6(usingIpv6Transport: Boolean): Boolean =
        usingIpv6Transport

    /**
     * viaRewriteUse for the account (v1.1.27, audit finding 9):
     * 0 only when the account actually runs on an IPv6 transport
     * over a NAT64/CLAT link (the middlebox's synthesized IPv6 Via
     * must not be copied into subsequent requests). An IPv4
     * account on a PREF64/CLAT link — including dual-stack links
     * that merely advertise a NAT64 prefix — keeps 1, the proven
     * pre-v1.1.26 value.
     */
    fun viaRewriteUse(
        isNat64OrClatNetwork: Boolean,
        usingIpv6Transport: Boolean
    ): Int = if (isNat64OrClatNetwork && usingIpv6Transport) 0 else 1

    fun formatHostForUri(host: String): String {
        val clean = host.trim()
        if (clean.isEmpty()) return ""
        return if (isIpv6Literal(clean) && !clean.startsWith("[")) "[$clean]" else clean
    }

    // ---- Registration defaults (v1.1.27, audit finding 11) ----
    // The stored-field defaults below are the entity defaults every
    // untouched account carries. Writing them explicitly into
    // PJSIP changed behaviour versus pre-v1.1.26 (where the fields
    // were left unset), so the engine now only writes a value the
    // user actually changed.

    const val DEFAULT_RTP_PORT_START = 4000
    const val DEFAULT_RTP_PORT_END = 4050

    /** True only when the user configured a non-default RTP range. */
    fun shouldApplyRtpPortRange(rtpPortStart: Int, rtpPortEnd: Int): Boolean =
        rtpPortStart != DEFAULT_RTP_PORT_START || rtpPortEnd != DEFAULT_RTP_PORT_END

    /** Clamped (start, range) for media transportConfig, or null to leave unset. */
    fun rtpPortRangeOrNull(rtpPortStart: Int, rtpPortEnd: Int): Pair<Long, Long>? {
        if (!shouldApplyRtpPortRange(rtpPortStart, rtpPortEnd)) return null
        val start = rtpPortStart.coerceIn(1024, 65534)
        val end = rtpPortEnd.coerceIn(start, 65535)
        return start.toLong() to (end - start).toLong()
    }

    enum class MediaIpv6UseAction { ENABLE, DISABLE, LEAVE_UNSET }

    /**
     * mediaConfig.ipv6Use handling: ENABLE on an IPv6 transport;
     * DISABLE only when the user opted into IPv6/Dual but this
     * attempt fell back to IPv4 (media must match signalling);
     * LEAVE_UNSET for the default IPv4 account on IPv4, exactly
     * as pre-v1.1.26.
     */
    fun mediaIpv6UseAction(
        usingIpv6Transport: Boolean,
        normalizedIpVersion: String
    ): MediaIpv6UseAction = when {
        usingIpv6Transport -> MediaIpv6UseAction.ENABLE
        normalizedIpVersion.trim().uppercase().let {
            it == "IPV6" || it.startsWith("DUAL")
        } -> MediaIpv6UseAction.DISABLE
        else -> MediaIpv6UseAction.LEAVE_UNSET
    }

    /**
     * srtpSecureSignaling = 0 is only written when SRTP is
     * Optional/Mandatory (it must be allowed over plain UDP
     * signalling to negotiate at all). With SRTP Off the field
     * stays unset, as pre-v1.1.26.
     */
    fun shouldSetSrtpSecureSignaling(normalizedSrtpMode: String): Boolean =
        normalizedSrtpMode.trim().lowercase() in setOf("optional", "mandatory")

    // ---- Endpoint STUN cache policy (v1.1.27, audit finding 7) ----

    /**
     * A STUN server value safe to hand to PJSIP's endpoint config:
     * `host` or `host:port` / `[ipv6]:port`, host a valid hostname
     * or IP literal, port 1–65535, no scheme/userinfo/params/
     * whitespace. An invalid cached value must never reach
     * libInit, where it could fail or stall every cold start with
     * no UI recovery.
     */
    fun isValidStunServer(raw: String?): Boolean {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > 270) return false
        if (clean.any { it.code <= 0x20 || it.code == 0x7F }) return false
        if (clean.any { it in ";@/?#\\" }) return false
        val host: String
        val port: Int?
        if (clean.startsWith("[")) {
            val close = clean.indexOf(']')
            if (close <= 0) return false
            host = clean.substring(1, close)
            val rest = clean.substring(close + 1)
            port = when {
                rest.isEmpty() -> null
                rest.startsWith(":") -> rest.substring(1).toIntOrNull() ?: return false
                else -> return false
            }
            if (!isIpv6Literal(host)) return false
        } else {
            val colon = clean.lastIndexOf(':')
            if (colon >= 0) {
                // A bare IPv6 literal without brackets is ambiguous
                // with host:port — reject it.
                if (clean.count { it == ':' } > 1) return false
                host = clean.substring(0, colon)
                port = clean.substring(colon + 1).toIntOrNull() ?: return false
            } else {
                host = clean
                port = null
            }
            if (!isIpv4Literal(host) && !isValidDnsHostname(host)) return false
        }
        if (port != null && port !in 1..65535) return false
        return true
    }

    /**
     * Endpoint STUN servers to configure at libInit from the
     * per-account opt-in map: valid values only, de-duplicated,
     * stable order (lowest account id first), capped so the
     * libInit probe stall stays bounded. One account can no
     * longer clobber another's opt-in (last-account-wins), and
     * removing the last ICE account yields an empty list.
     */
    fun selectEndpointStunServers(
        byAccountId: Map<Long, String>,
        maxServers: Int = 2
    ): List<String> =
        byAccountId.entries
            .sortedBy { it.key }
            .map { it.value.trim() }
            .filter { isValidStunServer(it) }
            .distinct()
            .take(maxServers.coerceAtLeast(0))

    // ---- Registration route-fallback policy (v1.1.27, findings 1/4/11) ----

    /** True for failures where walking to another route cannot help. */
    fun isAuthRegistrationFailure(code: Int): Boolean = code == 401 || code == 403

    /**
     * True when a registration event is a real failure that should
     * advance the route walk. Covers SIP error codes and the
     * native timeout shape (code 0 with an "Unregistered" /
     * "Registration Failed…" / "Request Timeout" status) — the
     * old check required status == "Registration Failed" exactly,
     * which statusForRegistration never produces, so timeouts
     * never advanced or reverted anything (audit finding 4).
     * Auth failures never advance (wrong credentials fail on every
     * route and walking only risks account lockout).
     */
    fun isRouteAdvancingRegistrationFailure(status: String, code: Int): Boolean {
        if (isAuthRegistrationFailure(code)) return false
        if (code in 400..699) return true
        if (code == 0) {
            return status == "Unregistered" ||
                status == "Request Timeout" ||
                status.startsWith("Registration Failed")
        }
        return false
    }

    /**
     * Whether, after a failure that advanced the retry counter to
     * [newRetryAttempt], the engine should schedule one re-add on
     * the next route instead of leaving PJSIP retrying the same
     * pinned route forever (audit finding 1). The walk is:
     * SRV targets in order → direct registrar host:port → (only
     * when caller-ID headers were sent) direct without PAI/RPID.
     * A Dual account on a dual-stack target also gets one
     * family-flip re-add. The default account (no SRV, no caller
     * ID, IPv4) never schedules: PJSIP's own retry on the direct
     * route is exactly the pre-v1.1.26 behaviour.
     */
    fun shouldScheduleRouteFallback(
        newRetryAttempt: Int,
        srvTargetCount: Int,
        callerIdHeadersSent: Boolean,
        dualFamilyFlipAvailable: Boolean = false
    ): Boolean {
        if (newRetryAttempt <= 0) return false
        val lastUsefulAttempt = srvTargetCount + if (callerIdHeadersSent) 1 else 0
        if (newRetryAttempt <= lastUsefulAttempt) return true
        return dualFamilyFlipAvailable && newRetryAttempt == 1
    }

    /**
     * Whether caller-ID (PAI/RPID) headers are suppressed on this
     * attempt: only after the direct route with headers has also
     * failed (attempt beyond the SRV walk), so a provider that
     * rejects PAI/RPID still registers instead of being pinned
     * out (audit finding 11). Headers are only ever sent when the
     * user actually set a caller ID — that check stays at the
     * call site.
     */
    fun callerIdHeadersSuppressed(retryAttempt: Int, srvTargetCount: Int): Boolean =
        retryAttempt > srvTargetCount
}
