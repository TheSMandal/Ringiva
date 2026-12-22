package app.netlify.ringiva.sip

/**
 * NAT64 / 464XLAT / IPv6 decision logic (v1.1.26).
 *
 * Adapted from DialDuo by Nazim U. Naeem (GPL-3.0),
 * SipRegistrationPolicy NAT64 section (upstream commits 10290358 +
 * 1cfa1dcf, 2026-12-21), narrowed to Ringiva's registration path:
 *  - viaRewriteUse is disabled ONLY on NAT64/CLAT links, where a
 *    carrier middlebox rewrites Via/received to a synthesized IPv6
 *    literal that would poison subsequent IPv4 requests.
 *  - contactRewriteUse stays 1 (DialDuo sets 0 for a PJSIP 2.5.0
 *    acc_check_nat_addr SIGABRT; Ringiva's rebuilt 2.5.5 library is
 *    phone-proven with contact rewrite on Alliance NAT, and turning
 *    it off risks incoming-call routing — recorded divergence).
 * Pure Kotlin, no Android/PJSIP dependency: unit-tested on the JVM.
 */
object Nat64Policy {

    fun isIpv4Literal(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        if (clean.isEmpty()) return false
        val parts = clean.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                (part.toIntOrNull()?.let { it in 0..255 } == true)
        }
    }

    fun isIpv6Literal(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
        if (clean.count { it == ':' } < 2) return false
        return clean.all { ch ->
            ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' || ch == ':' || ch == '.'
        }
    }

    fun isIpAddressLiteral(host: String): Boolean =
        isIpv4Literal(host) || isIpv6Literal(host)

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
                    val lower = clean.lowercase()
                    if (lower != "::1" && !lower.startsWith("fe80:")) {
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
        if (!isIpv6Literal(prefixHost)) return null

        val octets = cleanIpv4.split('.').mapNotNull { it.toIntOrNull() }
        if (octets.size != 4) return null

        val highHextet = ((octets[0] shl 8) or octets[1]).toString(16)
        val lowHextet = ((octets[2] shl 8) or octets[3]).toString(16)
        val normalizedPrefix = when {
            prefixHost.endsWith("::") -> prefixHost
            prefixHost.endsWith(":") -> "$prefixHost:"
            else -> {
                val expanded = expandIpv6PrefixHextets(prefixHost) ?: return null
                expanded.take(6).joinToString(":") + ":"
            }
        }
        return "$normalizedPrefix$highHextet:$lowHextet"
    }

    private fun expandIpv6PrefixHextets(ipv6: String): List<String>? {
        val clean = ipv6.substringBefore('%')
        val sides = clean.split("::")
        if (sides.size > 2) return null
        val left = if (sides[0].isEmpty()) emptyList() else sides[0].split(':')
        val right = if (sides.size == 2 && sides[1].isNotEmpty()) sides[1].split(':') else emptyList()
        val missing = 8 - (left.size + right.size)
        if (missing < 0) return null
        val zeros = if (sides.size == 2) List(missing) { "0" } else emptyList()
        val full = left + zeros + right
        if (full.size != 8) return null
        return full.map { it.trimStart('0').ifEmpty { "0" }.lowercase() }
    }

    private val nat64SipLineRegex = Regex(
        """^(?:Via|Contact|c=|o=|a=rtcp:)""",
        RegexOption.IGNORE_CASE
    )
    private val ipv6CandidateRegex = Regex(
        """\[([0-9a-fA-F:]+)]|IN\s+IP6\s+([0-9a-fA-F:]+)|received=([0-9a-fA-F:]+)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Extracts a NAT64 IPv6 address from a raw SIP message or SDP body
     * when a carrier NAT64/SIP-ALG middlebox rewrites Via, Contact,
     * c=, o= or a=rtcp: lines to a synthesized IPv6 literal.
     */
    fun detectNat64Ipv6Rewrite(rawMessageOrSdp: String?, nat64Prefix: String? = null): String? {
        if (rawMessageOrSdp.isNullOrBlank()) return null
        val matchPrefixes = buildList {
            add("64:ff9b:")
            val clean = nat64Prefix?.trim()?.substringBefore('/')?.trim()
                ?.removePrefix("[")?.removeSuffix("]")
            if (!clean.isNullOrBlank() && isIpv6Literal(clean)) {
                val expanded = expandIpv6PrefixHextets(clean)
                if (expanded != null) {
                    add(expanded.take(3).joinToString(":") + ":")
                    val compactPrefix = clean.substringBefore("::").lowercase()
                    if (compactPrefix.isNotEmpty()) add("$compactPrefix:")
                }
            }
        }.distinct()

        for (rawLine in rawMessageOrSdp.lineSequence()) {
            val line = rawLine.trim()
            if (!nat64SipLineRegex.containsMatchIn(line)) continue
            for (match in ipv6CandidateRegex.findAll(line)) {
                val candidate = match.groupValues
                    .drop(1)
                    .firstOrNull { it.isNotBlank() }
                    ?.trim()
                    ?: continue
                if (!isIpv6Literal(candidate)) continue
                val lower = candidate.lowercase()
                if (matchPrefixes.any { lower.startsWith(it) }) return candidate
                val expandedCandidate = expandIpv6PrefixHextets(lower)
                if (expandedCandidate != null) {
                    val candidateHead = expandedCandidate.take(3).joinToString(":") + ":"
                    if (matchPrefixes.any { it == candidateHead }) return candidate
                }
            }
        }
        return null
    }

    /**
     * Whether this registration attempt should use an IPv6 transport.
     * Ringiva's ipVersion account setting is the user's explicit
     * choice and wins first; otherwise DialDuo's attempt logic:
     * IPv6 literal / IPv6-only target / forced NAT64 always; dual-
     * stack or NAT64 fallback alternates on retries.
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
        when (ipVersionSetting.trim().uppercase()) {
            "IPV6" -> return true
            "IPV4" -> {
                // Explicit IPv4: only an IPv6-literal/only target or a
                // detected NAT64 rewrite may override, otherwise the
                // account could never register at all.
                return isIpv6Literal || isIpv6Only || forceNat64Ipv6
            }
        }
        // "Dual" (and any legacy/unknown value): family follows target.
        if (isIpv6Literal || isIpv6Only || forceNat64Ipv6) return true
        if ((isDualStack || hasNat64Fallback) && retryAttempt > 0) {
            return retryAttempt % 2 == 1
        }
        return false
    }

    /** Media IPv6 follows the signalling transport family. */
    fun shouldEnableMediaIpv6(usingIpv6Transport: Boolean): Boolean =
        usingIpv6Transport

    /**
     * viaRewriteUse for the account: 0 on NAT64/CLAT links (the
     * middlebox's synthesized IPv6 Via must not be copied into IPv4
     * requests), 1 everywhere else (today's proven behaviour).
     */
    fun viaRewriteUse(isNat64OrClatNetwork: Boolean): Int =
        if (isNat64OrClatNetwork) 0 else 1

    fun formatHostForUri(host: String): String {
        val clean = host.trim()
        if (clean.isEmpty()) return ""
        return if (isIpv6Literal(clean) && !clean.startsWith("[")) "[$clean]" else clean
    }
}
