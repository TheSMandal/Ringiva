package app.netlify.ringiva.data

/**
 * Canonical phone-number keys + blocked-caller matching (v1.1.25,
 * audit M-05). Pure Kotlin, no Android imports: unit-tested on the JVM.
 *
 * The old matcher exact-compared format-sensitive normalised strings,
 * so blocking "9775663225" did not block "+919775663225", "919775663225"
 * or "09775663225" — the same caller rang through under another
 * presentation format. Both sides are now reduced to a canonical key:
 *
 *  - digits only (display name / SIP scheme / host / params stripped);
 *  - a leading international "00" prefix is dropped;
 *  - numbers longer than 10 digits reduce to their last 10 digits, so
 *    country-code (+91…), bare-91 and national-trunk (0…) forms of the
 *    same Indian mobile / landline all share one key;
 *  - numbers of 10 digits or fewer keep their exact digits. This is
 *    the short-code guard: a 5-digit service code only ever matches
 *    itself, never a longer number that merely ends with it, and a
 *    short code is never trunk-stripped into a different code.
 */
object PhoneCanonical {

    /** User/number part of a SIP URI or plain number, pure-Kotlin twin
     *  of SipUriUtils.extractUserOrNumber (which needs Android). */
    fun userPart(raw: String): String {
        if (raw.isBlank()) return ""
        var cleaned = raw.trim()
        if (cleaned.contains("<") && cleaned.contains(">")) {
            val start = cleaned.indexOf('<')
            val end = cleaned.indexOf('>')
            if (end > start) cleaned = cleaned.substring(start + 1, end).trim()
        }
        cleaned = cleaned.removePrefix("sips:").removePrefix("sip:")
            .removePrefix("SIPS:").removePrefix("SIP:")
        cleaned = cleaned.substringBefore(";").substringBefore("?")
        if (cleaned.contains("@")) cleaned = cleaned.substringBefore("@")
        return cleaned.trim().removeSurrounding("\"").removeSurrounding("'")
    }

    fun digits(raw: String): String = userPart(raw).filter { it.isDigit() }

    /** Canonical comparison key, "" when there are no digits at all. */
    fun canonicalKey(raw: String): String {
        var d = digits(raw)
        if (d.isEmpty()) return ""
        if (d.startsWith("00") && d.length > 4) d = d.drop(2)
        return if (d.length > 10) d.takeLast(10) else d
    }

    /** Every presentation form a prefix rule may legitimately match:
     *  full digits, canonical key, and the national-trunk form. */
    fun forms(raw: String): Set<String> {
        var d = digits(raw)
        if (d.isEmpty()) return emptySet()
        if (d.startsWith("00") && d.length > 4) d = d.drop(2)
        val canonical = canonicalKey(raw)
        val out = mutableSetOf(d, canonical)
        if (canonical.length == 10) out.add("0$canonical")
        return out
    }

    fun sameNumber(a: String, b: String): Boolean {
        val ka = canonicalKey(a)
        return ka.isNotEmpty() && ka == canonicalKey(b)
    }

    /** Canonical "user@host" for SIP-URI rules: scheme, brackets,
     *  display name, params and host port stripped, lower-cased. */
    fun canonicalSipUri(raw: String): String {
        var cleaned = raw.trim()
        if (cleaned.contains("<") && cleaned.contains(">")) {
            val start = cleaned.indexOf('<')
            val end = cleaned.indexOf('>')
            if (end > start) cleaned = cleaned.substring(start + 1, end).trim()
        }
        cleaned = cleaned.removePrefix("sips:").removePrefix("sip:")
            .removePrefix("SIPS:").removePrefix("SIP:")
        cleaned = cleaned.substringBefore(";").substringBefore("?")
            .trim().removeSurrounding("\"").removeSurrounding("'")
        if (!cleaned.contains("@")) return cleaned.lowercase()
        val user = cleaned.substringBefore("@").trim().lowercase()
        // Strip a host port (but leave a bracketed IPv6 host alone).
        var host = cleaned.substringAfter("@").trim().lowercase()
        if (!host.startsWith("[")) host = host.substringBefore(":")
        return "$user@$host"
    }
}

/**
 * Blocked-caller decision for one stored rule. The engine delegate
 * (SipAccountDelegate.isBlockedCaller) must call [isBlocked] instead
 * of its old exact-string comparison; the rule types are the stored
 * BlockedNumberEntity.blockType values.
 */
object BlockedMatcher {

    const val TYPE_NUMBER = "Number"
    const val TYPE_SIP_URI = "SipUri"
    const val TYPE_PREFIX = "Prefix"
    const val TYPE_ANONYMOUS = "Anonymous"

    private val ANONYMOUS_USERS = setOf(
        "", "anonymous", "unknown", "withheld", "private", "unavailable", "restricted"
    )

    fun isAnonymousUser(user: String): Boolean =
        user.trim().lowercase() in ANONYMOUS_USERS

    fun matches(
        pattern: String,
        blockType: String,
        remoteUri: String,
        remoteContact: String = ""
    ): Boolean {
        val remoteUser = PhoneCanonical.userPart(remoteUri)
            .ifBlank { PhoneCanonical.userPart(remoteContact) }
        return when (blockType) {
            TYPE_ANONYMOUS -> isAnonymousUser(remoteUser)
            TYPE_PREFIX -> matchesPrefix(pattern, remoteUri, remoteContact)
            TYPE_SIP_URI -> matchesSipUri(pattern, remoteUri, remoteContact)
            else -> matchesNumber(pattern, remoteUri, remoteContact)
        }
    }

    fun isBlocked(
        rules: List<Pair<String, String>>, // (pattern, blockType)
        remoteUri: String,
        remoteContact: String = ""
    ): Boolean = rules.any { (pattern, type) ->
        pattern.isNotBlank() && matches(pattern, type, remoteUri, remoteContact)
    }

    private fun matchesNumber(pattern: String, remoteUri: String, remoteContact: String): Boolean {
        // A "Number" rule that actually holds a URI / alpha user is
        // matched as one, so old rows keep working.
        if (pattern.contains("@") || PhoneCanonical.digits(pattern).isEmpty()) {
            return matchesSipUri(pattern, remoteUri, remoteContact)
        }
        val key = PhoneCanonical.canonicalKey(pattern)
        if (key.isEmpty()) return false
        return key == PhoneCanonical.canonicalKey(remoteUri) ||
            (remoteContact.isNotBlank() && key == PhoneCanonical.canonicalKey(remoteContact))
    }

    private fun matchesPrefix(pattern: String, remoteUri: String, remoteContact: String): Boolean {
        var prefixDigits = pattern.filter { it.isDigit() }
        if (prefixDigits.startsWith("00") && prefixDigits.length > 4) {
            prefixDigits = prefixDigits.drop(2)
        }
        if (prefixDigits.isEmpty()) {
            // Alpha prefix (e.g. an extension range): match the user part.
            val prefix = pattern.trim().lowercase()
            if (prefix.isEmpty()) return false
            return PhoneCanonical.userPart(remoteUri).lowercase().startsWith(prefix) ||
                PhoneCanonical.userPart(remoteContact).lowercase().startsWith(prefix)
        }
        // A prefix written with the Indian country code ("919775…")
        // must also match the bare national presentation ("9775…"),
        // and vice versa via the canonical form in forms().
        val prefixes = mutableSetOf(prefixDigits)
        if (prefixDigits.startsWith("91") && prefixDigits.length >= 5) {
            prefixes.add(prefixDigits.drop(2))
        }
        val remoteForms = PhoneCanonical.forms(remoteUri) +
            PhoneCanonical.forms(remoteContact)
        return remoteForms.any { form ->
            prefixes.any { prefix -> form.startsWith(prefix) }
        }
    }

    private fun matchesSipUri(pattern: String, remoteUri: String, remoteContact: String): Boolean {
        val wanted = PhoneCanonical.canonicalSipUri(pattern)
        if (wanted.isEmpty()) return false
        for (candidate in listOf(remoteUri, remoteContact)) {
            if (candidate.isBlank()) continue
            val got = PhoneCanonical.canonicalSipUri(candidate)
            if (got == wanted) return true
            val wantedUser = wanted.substringBefore("@")
            val gotUser = got.substringBefore("@")
            val wantedHost = wanted.substringAfter("@", "")
            val gotHost = got.substringAfter("@", "")
            // Pattern without a host matches the user on any host;
            // numeric users compare canonically (+91… == bare …)
            // when the hosts agree or the pattern has none.
            if (wantedHost.isEmpty() || wantedHost == gotHost) {
                if (wantedUser == gotUser) return true
                if (PhoneCanonical.sameNumber(wantedUser, gotUser)) return true
            }
        }
        return false
    }

    /** Dedupe key for a new rule: same type + same canonical target
     *  is the same rule, whatever presentation format was typed. */
    fun dedupeKey(pattern: String, blockType: String): String = when (blockType) {
        TYPE_ANONYMOUS -> TYPE_ANONYMOUS
        TYPE_SIP_URI -> "$TYPE_SIP_URI:${PhoneCanonical.canonicalSipUri(pattern)}"
        TYPE_PREFIX -> "$TYPE_PREFIX:${pattern.filter { it.isDigit() }.ifEmpty { pattern.trim().lowercase() }}"
        else -> "$TYPE_NUMBER:${PhoneCanonical.canonicalKey(pattern).ifEmpty { pattern.trim().lowercase() }}"
    }

    /**
     * Honest validation for creating a rule. Returns an error message
     * in the app's existing style, or null when the rule is usable.
     * Prefixes need at least 3 digits so a 1–2 digit prefix cannot
     * silently block a whole numbering range by accident.
     */
    fun validateNewRule(pattern: String, blockType: String): String? {
        val trimmed = pattern.trim()
        return when (blockType) {
            TYPE_ANONYMOUS -> null
            TYPE_PREFIX -> {
                val digits = trimmed.filter { it.isDigit() }
                when {
                    trimmed.isEmpty() -> "Enter a prefix to block"
                    digits.isNotEmpty() && digits.length < 3 ->
                        "Prefix must be at least 3 digits"
                    digits.isEmpty() && trimmed.length < 3 ->
                        "Prefix must be at least 3 characters"
                    else -> null
                }
            }
            TYPE_SIP_URI ->
                if (trimmed.isEmpty()) "Enter a SIP URI to block" else null
            else ->
                if (trimmed.isEmpty()) "Enter a number to block" else null
        }
    }
}
