package app.netlify.ringiva.data.preferences

data class CountryDialingInfo(
    val isoCode: String,
    val countryName: String,
    val dialCode: String,
    val flagEmoji: String
)

object CountryDialingHelper {

    val DEFAULT_COUNTRY = CountryDialingInfo(
        isoCode = "IN",
        countryName = "India",
        dialCode = "+91",
        flagEmoji = "🇮🇳"
    )

    val COUNTRIES = listOf(
        CountryDialingInfo("IN", "India", "+91", "🇮🇳"),
        CountryDialingInfo("BD", "Bangladesh", "+880", "🇧🇩"),
        CountryDialingInfo("US", "United States", "+1", "🇺🇸"),
        CountryDialingInfo("GB", "United Kingdom", "+44", "🇬🇧"),
        CountryDialingInfo("AE", "UAE", "+971", "🇦🇪"),
        CountryDialingInfo("CA", "Canada", "+1", "🇨🇦"),
        CountryDialingInfo("AU", "Australia", "+61", "🇦🇺"),
        CountryDialingInfo("DE", "Germany", "+49", "🇩🇪"),
        CountryDialingInfo("FR", "France", "+33", "🇫🇷"),
        CountryDialingInfo("SA", "Saudi Arabia", "+966", "🇸🇦"),
        CountryDialingInfo("SG", "Singapore", "+65", "🇸🇬"),
        CountryDialingInfo("MY", "Malaysia", "+60", "🇲🇾"),
        CountryDialingInfo("PK", "Pakistan", "+92", "🇵🇰"),
        CountryDialingInfo("NP", "Nepal", "+977", "🇳🇵"),
        CountryDialingInfo("LK", "Sri Lanka", "+94", "🇱🇰"),
        CountryDialingInfo("ID", "Indonesia", "+62", "🇮🇩"),
        CountryDialingInfo("PH", "Philippines", "+63", "🇵🇭"),
        CountryDialingInfo("QA", "Qatar", "+974", "🇶🇦"),
        CountryDialingInfo("KW", "Kuwait", "+965", "🇰🇼"),
        CountryDialingInfo("OM", "Oman", "+968", "🇴🇲"),
        CountryDialingInfo("JP", "Japan", "+81", "🇯🇵"),
        CountryDialingInfo("CN", "China", "+86", "🇨🇳"),
        CountryDialingInfo("BR", "Brazil", "+55", "🇧🇷"),
        CountryDialingInfo("ZA", "South Africa", "+27", "🇿🇦"),
        CountryDialingInfo("IT", "Italy", "+39", "🇮🇹"),
        CountryDialingInfo("ES", "Spain", "+34", "🇪🇸"),
        CountryDialingInfo("NL", "Netherlands", "+31", "🇳🇱"),
        CountryDialingInfo("SE", "Sweden", "+46", "🇸🇪"),
        CountryDialingInfo("CH", "Switzerland", "+41", "🇨🇭"),
        CountryDialingInfo("NZ", "New Zealand", "+64", "🇳🇿")
    )

    fun findByIso(iso: String): CountryDialingInfo {
        return COUNTRIES.find { it.isoCode.equals(iso, ignoreCase = true) } ?: DEFAULT_COUNTRY
    }

    /**
     * Normalizes outgoing destination number:
     * - Respects valid SIP URIs (sip:user@example.com or user@domain.com) -> unchanged.
     * - Respects numbers already prefixed with '+' (e.g. +8801712345678) -> unchanged.
     * - Respects short PBX extensions and feature codes (e.g. *43, 1001, 8000) -> unchanged.
     * - If number begins with dial code without '+' (e.g. 919876543210 for +91), normalizes to +919876543210
     *   without duplicating (+91919876543210).
     * - If user enters national number (e.g. 9876543210 or 09876543210), strips leading 0 and prefixes selected dial code.
     */
    fun normalizeOutgoingNumber(input: String, country: CountryDialingInfo = DEFAULT_COUNTRY): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""

        // 1. Check for SIP URI. A SIP URI never contains whitespace — strip
        // it (DialDuo formatDialUri parity). A display-formatted history
        // number such as "sip:+91 97756 63225@domain" would otherwise reach
        // PJSIP and be rejected as an invalid URI.
        if (trimmed.startsWith("sip:", ignoreCase = true) || trimmed.contains("@")) {
            return trimmed.filter { !it.isWhitespace() }
        }

        // 2. If user already entered an international number beginning with '+',
        // respect it as-is — but strip display formatting (spaces, dashes,
        // parentheses). Call history stores display-formatted numbers such as
        // "+91 97756 63225"; returning those unchanged builds
        // "sip:+91 97756 63225@domain", which pjsua_call_make_call rejects.
        if (trimmed.startsWith("+")) {
            return "+" + trimmed.filter { it.isDigit() }
        }

        // 3. Short PBX extensions, feature codes (e.g. *43, #, or <= 5 digits) remain local
        if (trimmed.contains("*") || trimmed.contains("#") || trimmed.length <= 5) {
            return trimmed
        }

        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.isEmpty()) return trimmed

        val dialCodeDigits = country.dialCode.filter { it.isDigit() }

        // 4. Handle international dialing prefix '00' (e.g. 0091... -> +91...)
        if (digitsOnly.startsWith("00") && digitsOnly.length > 4) {
            return "+" + digitsOnly.removePrefix("00")
        }

        // 5. If user already typed the dial code digits at the start (e.g. 919876543210 for India)
        // ensure we do NOT produce +9191...
        if (dialCodeDigits.isNotEmpty() && digitsOnly.startsWith(dialCodeDigits) && digitsOnly.length >= dialCodeDigits.length + 7) {
            return "+$digitsOnly"
        }

        // 6. Remove national trunk prefix '0' if present (e.g. 09876543210 -> 9876543210)
        val cleanLocal = if (digitsOnly.startsWith("0")) digitsOnly.substring(1) else digitsOnly

        return "${country.dialCode}$cleanLocal"
    }
}
