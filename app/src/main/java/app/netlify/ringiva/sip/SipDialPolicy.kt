package app.netlify.ringiva.sip

/**
 * Pure dial-URI policy (FIX 1.1.23, DialDuo d1d539e SipDialPolicy
 * adapted). Extracted from SipEngine.startOutgoingCall so the URI
 * handed to pjsua_call_make_call is built in one testable place.
 *
 * Behaviour for ordinary input is byte-identical to the old inline
 * code: whitespace is stripped (history stores display-formatted
 * numbers like "+91 97756 63225"), an explicit sip:/sips: URI passes
 * through, a bare user@host gets the scheme, and a plain number is
 * addressed to the account's registrar host (the single resolver,
 * FIX 1.1.17). Added on top: unsafe control characters are stripped,
 * and an empty user part is rejected before PJSIP ever sees it.
 */
object SipDialPolicy {

    /** Removes ISO control characters (NUL, ESC, DEL, …) that must
     *  never reach a SIP URI. Whitespace is handled by the caller
     *  strip in [formatDialUri]; tab/newline are control chars too
     *  and are removed here as well. */
    fun stripUnsafeControlChars(raw: String): String =
        raw.filterNot { it.isISOControl() }

    /**
     * The destination SIP URI for [destination] dialled via an account
     * whose registrar host is [registrarHost] (already resolved by
     * SipRegistrar — this function never picks a host itself).
     */
    fun formatDialUri(destination: String, registrarHost: String): String {
        val cleanDest = stripUnsafeControlChars(destination)
            .filter { !it.isWhitespace() }
        return when {
            cleanDest.startsWith("sip:", ignoreCase = true) ||
                cleanDest.startsWith("sips:", ignoreCase = true) -> cleanDest
            cleanDest.contains("@") -> "sip:$cleanDest"
            else -> "sip:$cleanDest@$registrarHost"
        }
    }

    /**
     * True when [uri] has a non-empty user part (`sip:<user>@<host>`).
     * An empty user part (`sip:@host`) is not dialable — PJSIP would
     * fail obscurely, so the caller rejects it with an honest error.
     */
    fun hasDialableUserPart(uri: String): Boolean {
        val afterScheme = when {
            uri.startsWith("sip:", ignoreCase = true) -> uri.substring(4)
            uri.startsWith("sips:", ignoreCase = true) -> uri.substring(5)
            else -> uri
        }
        val userPart = afterScheme.substringBefore("@")
        return userPart.isNotBlank() && afterScheme.contains("@")
    }
}
