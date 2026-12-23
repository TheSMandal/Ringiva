package app.netlify.ringiva.data

import android.telephony.PhoneNumberUtils
import java.util.Locale

/**
 * Robust SIP URI and Phone Number parser and formatter for Ringiva.
 * Eliminates duplicate labels, strips ugly protocol noise (sip:, sips:, ports, transport params),
 * and creates clean display identities for Incoming, Outgoing, Active, History and Notifications.
 */
object SipUriUtils {

    data class CallerIdentity(
        val displayName: String,
        val displayNumber: String,
        val rawUri: String,
        val accountOrVia: String? = null,
        val isKnownContact: Boolean = false,
        val avatarColorHex: String = "#5CB82A"
    )

    /**
     * Extracts the raw username or phone number portion from a SIP URI or phone input.
     * Examples:
     * - "<sip:+919775663225@10.22.254.2:5060;user=phone>" -> "+919775663225"
     * - "sip:samim@voiphone.org" -> "samim"
     * - "\"Samim Mandal\" <sip:9775663225@10.22.254.2>" -> "9775663225"
     * - "+919775663225" -> "+919775663225"
     */
    fun extractUserOrNumber(raw: String): String {
        if (raw.isBlank()) return ""
        var cleaned = raw.trim()

        // If enclosed in angle brackets e.g. <sip:...>
        if (cleaned.contains("<") && cleaned.contains(">")) {
            val start = cleaned.indexOf('<')
            val end = cleaned.indexOf('>')
            if (end > start) {
                cleaned = cleaned.substring(start + 1, end).trim()
            }
        }

        // Remove SIP URI prefixes
        cleaned = cleaned.removePrefix("sips:").removePrefix("sip:")

        // Remove parameters after semicolon or question mark
        if (cleaned.contains(";")) {
            cleaned = cleaned.substringBefore(";")
        }
        if (cleaned.contains("?")) {
            cleaned = cleaned.substringBefore("?")
        }

        // Remove host / domain after '@'
        if (cleaned.contains("@")) {
            cleaned = cleaned.substringBefore("@")
        }

        return cleaned.trim().removeSurrounding("\"").removeSurrounding("'")
    }

    /**
     * Extracts the host/domain portion of a SIP URI, e.g. "sip:100@voiphone.org" -> "voiphone.org".
     */
    fun extractDomain(raw: String): String? {
        if (!raw.contains("@")) return null
        val afterAt = raw.substringAfter("@")
        val cleanDomain = afterAt.substringBefore(";").substringBefore(":").substringBefore(">").trim()
        return if (cleanDomain.isNotBlank() && !cleanDomain.matches(Regex("^[0-9.]+$"))) {
            cleanDomain
        } else null
    }

    /**
     * Extracts display name embedded in quotes, e.g. "\"Samim Mandal\" <sip:9775663225@domain>" -> "Samim Mandal".
     */
    fun extractEmbeddedName(raw: String): String? {
        if (raw.contains("\"")) {
            val parts = raw.split("\"")
            if (parts.size >= 3 && parts[1].isNotBlank()) {
                val candidate = parts[1].trim()
                if (candidate.isNotBlank() && !candidate.startsWith("sip:", ignoreCase = true)) {
                    return candidate
                }
            }
        }
        if (raw.contains("<")) {
            val beforeAngle = raw.substringBefore("<").trim().removeSurrounding("\"")
            if (beforeAngle.isNotBlank() && !beforeAngle.startsWith("sip:", ignoreCase = true)) {
                return beforeAngle
            }
        }
        return null
    }

    /**
     * Normalizes digits for phone number matching:
     * Keeps leading '+' if present, strips spaces, dashes, parentheses, dots.
     */
    fun normalizePhoneNumber(number: String): String {
        if (number.isBlank()) return ""
        val hasPlus = number.trim().startsWith("+")
        val digits = number.filter { it.isDigit() }
        return if (hasPlus) "+$digits" else digits
    }

    /**
     * Formats a phone number for user-friendly display.
     * Examples:
     * - "+919775663225" -> "+91 97756 63225" (Indian 10-digit mobile)
     * - "9775663225" -> "97756 63225"
     * - "+15550192831" -> "+1 (555) 019-2831"
     */
    fun formatDisplayNumber(raw: String): String {
        val user = extractUserOrNumber(raw)
        if (user.isBlank()) return raw
        val clean = normalizePhoneNumber(user)

        // If it's not a phone number (e.g. contains alpha characters or an extension like "echo", "*43", "100")
        if (user.any { it.isLetter() } || user.startsWith("*") || user.length < 5) {
            return user
        }

        // Indian mobile number formatting: +91 XXXXX XXXXX or 10-digit XXXXX XXXXX
        if (clean.startsWith("+91") && clean.length == 13) {
            val p1 = clean.substring(0, 3) // +91
            val p2 = clean.substring(3, 8)
            val p3 = clean.substring(8, 13)
            return "$p1 $p2 $p3"
        } else if (clean.startsWith("91") && clean.length == 12 && !clean.startsWith("+")) {
            val p1 = "+91"
            val p2 = clean.substring(2, 7)
            val p3 = clean.substring(7, 12)
            return "$p1 $p2 $p3"
        } else if (clean.length == 10 && !clean.startsWith("+")) {
            val p1 = clean.substring(0, 5)
            val p2 = clean.substring(5, 10)
            return "$p1 $p2"
        } else if (clean.startsWith("+1") && clean.length == 12) {
            val area = clean.substring(2, 5)
            val mid = clean.substring(5, 8)
            val last = clean.substring(8, 12)
            return "+1 ($area) $mid-$last"
        }

        // Fallback: Use Android telephony PhoneNumberUtils if available
        return try {
            PhoneNumberUtils.formatNumber(clean, Locale.getDefault().country) ?: user
        } catch (_: Throwable) {
            user
        }
    }

    /**
     * True when a string looks like a SIP URI in ANY form — with or
     * without angle brackets, with or without the "sip:" prefix, quoted
     * or bare. PJSIP hands the same caller in different forms
     * ("sip:9197...@10.22.254.2:5060" vs "<sip:9197...@10.22.254.2:5060>"),
     * so an exact-equality check is not enough: strip brackets/quotes
     * first, then reject anything that still contains "sip:", "@" or
     * brackets. A real person's name never contains those.
     */
    fun looksLikeSipUri(candidate: String): Boolean {
        val s = candidate.trim().trim('"', '\'', '<', '>', ' ')
        if (s.isEmpty()) return false
        val lower = s.lowercase()
        return lower.contains("sip:") || lower.contains("sips:") ||
            s.contains("@") || s.contains("<") || s.contains(">")
    }

    /**
     * True when two strings are the SAME phone number in different
     * formats ("+91 97756 63225" vs "919775663225" vs "9775663225").
     * Compares digits only, ignoring a leading + and a country-code
     * prefix (last 10 digits). Blank/non-numeric strings never match
     * — "Ringiva" vs "SIP Call Service" are two different labels,
     * not one number shown twice.
     */
    fun samePhoneNumber(a: String, b: String): Boolean {
        val da = normalizePhoneNumber(a).trimStart('+')
        val db = normalizePhoneNumber(b).trimStart('+')
        if (da.isBlank() || db.isBlank()) return false
        if (da == db) return true
        return da.length >= 10 && db.length >= 10 && da.takeLast(10) == db.takeLast(10)
    }

    /**
     * True when a name candidate IS the caller's number in any format
     * ("919775663225", "+919775663225", "+91 97756 63225",
     * "9775663225"). A provider that sends the raw digits as the
     * display name (P-Asserted-Identity / From) must never have those
     * digits accepted as a "name" — the caller then shows ONLY the
     * formatted number, once. Digit comparison, never string
     * inequality: the incoming screen re-derives identity from
     * already-clean session values, and a string check misses
     * "919775663225" against the formatted "+91 97756 63225".
     * A real name never matches: samePhoneNumber is false for
     * non-numeric strings.
     */
    fun isNumberAsName(candidate: String, formattedNumber: String, extractedUser: String): Boolean {
        return samePhoneNumber(candidate, formattedNumber) ||
            samePhoneNumber(candidate, extractedUser)
    }

    /**
     * Placeholder labels a network / From header sends instead of a
     * real name for a withheld caller. Exactly the five labels from
     * the caller-identity findings, plus "restricted" — already
     * treated as an anonymous label by BlockedMatcher's
     * ANONYMOUS_USERS in this codebase. Nothing broader: compound
     * labels ("Private Number", "Unknown Caller") are NOT rejected,
     * there is no evidence a provider sends them and a real contact
     * could carry such a name.
     */
    private val PLACEHOLDER_LABELS = setOf(
        "anonymous", "unknown", "withheld", "private", "unavailable", "restricted"
    )

    /**
     * True when a name candidate is only a placeholder label
     * ("Anonymous", " unknown ", "\"Withheld\"") — never a real name,
     * on any surface. Applied uniformly, including to a saved
     * contact literally named e.g. "Unknown": the session,
     * notification and stored-history surfaces carry only the
     * resolved name string, with no record of where it came from,
     * so exempting the contact at buildIdentity/historyStoreName
     * time could not be honoured downstream and the surfaces would
     * disagree. A placeholder-named contact therefore shows the
     * number (isKnownContact still reports the match), and a
     * placeholder at any precedence level falls through to the next
     * one (contact > CNAP > From > formatted number).
     */
    fun isPlaceholderLabel(candidate: String): Boolean =
        candidate.trim().trim('"', '\'').trim().lowercase() in PLACEHOLDER_LABELS

    /**
     * Name to STORE in call history for a call: never a SIP URI, never
     * a placeholder label, never a duplicate of the number. Same
     * precedence as buildIdentity: the saved contact's name first,
     * then the session candidate (CNAP / From name), then the
     * formatted number. A withheld caller with no usable number
     * stores "Unknown" (what historyDisplay shows for such a row),
     * never the placeholder itself.
     */
    fun historyStoreName(candidateName: String, number: String, resolvedContactName: String?): String {
        // A placeholder "number" (sip:anonymous@…) is no number.
        val formatted = formatDisplayNumber(number)
            .let { if (isPlaceholderLabel(it)) "" else it }
        val candidate = candidateName.trim()
        val contact = resolvedContactName?.trim()
        fun String.isRealName(): Boolean = isNotBlank() && !looksLikeSipUri(this) &&
            !isPlaceholderLabel(this) &&
            (formatted.isBlank() ||
                (!samePhoneNumber(this, formatted) && this != formatted))
        if (contact != null && contact.isRealName()) return contact
        if (candidate.isRealName()) return candidate
        if (formatted.isNotBlank()) return formatted
        // Nothing usable: a placeholder candidate/number is a
        // withheld caller, stored as "Unknown" (a URI candidate with
        // no number likewise — never store the URI itself);
        // genuinely blank input keeps the old blank fall-through.
        return if (isPlaceholderLabel(candidate) || isPlaceholderLabel(number) ||
            looksLikeSipUri(candidate) ||
            (contact != null && isPlaceholderLabel(contact))
        ) {
            "Unknown"
        } else {
            candidate.ifBlank { number }
        }
    }

    /** Display lines for one stored history record. Unsaved callers show
     *  ONLY the formatted number, once (number = "" means "no second
     *  line"); saved callers show name + formatted number. A stored URI
     *  as the name (old records) is sanitised here, so already-stored
     *  rows display correctly without rewriting the database. */
    data class HistoryDisplay(val name: String, val number: String)

    fun historyDisplay(storedName: String, storedNumber: String, storedUri: String = ""): HistoryDisplay {
        // A placeholder "number" (sip:anonymous@…) is no number, and
        // a stored placeholder name (old rows) is not a real name.
        val formatted = formatDisplayNumber(storedNumber.ifBlank { storedUri })
            .let { if (isPlaceholderLabel(it)) "" else it }
        val name = storedName.trim()
        val isRealName = name.isNotBlank() && !looksLikeSipUri(name) &&
            !isPlaceholderLabel(name) &&
            (formatted.isBlank() ||
                (!samePhoneNumber(name, formatted) && name != formatted))
        return if (isRealName) {
            HistoryDisplay(name, formatted)
        } else {
            HistoryDisplay(
                name = formatted.ifBlank {
                    if (looksLikeSipUri(name) || isPlaceholderLabel(name)) {
                        "Unknown"
                    } else {
                        name.ifBlank { "Unknown" }
                    }
                },
                number = ""
            )
        }
    }

    /** Display lines for a call NOTIFICATION (incoming + active). Same
     *  rule as the incoming screen: a raw SIP URI is never a name.
     *  Unsaved -> title = ONLY the formatted +91 number, number = ""
     *  (the builder then shows "Incoming VoIP call" as the body, no
     *  duplicate number line); saved -> title = name, number =
     *  formatted +91 number. A non-numeric label that is not a URI
     *  ("Ringiva") is kept as-is — it is a real label, not a number
     *  shown twice. CNAP/network names follow the same precedence as
     *  buildIdentity (they arrive already resolved in `name`). */
    data class NotificationDisplay(val title: String, val number: String)

    fun notificationDisplay(name: String, number: String): NotificationDisplay {
        val cleanName = name.trim()
        // A placeholder "number" (sip:anonymous@…) is no number, and
        // a placeholder name is not a real name: a withheld caller
        // shows the number once, or — with no usable number — the
        // builder's generic "Incoming Call" fallback (empty title).
        val formatted = formatDisplayNumber(number)
            .let { if (isPlaceholderLabel(it)) "" else it }
        val isRealName = cleanName.isNotBlank() && !looksLikeSipUri(cleanName) &&
            !isPlaceholderLabel(cleanName) &&
            (formatted.isBlank() ||
                (!samePhoneNumber(cleanName, formatted) && cleanName != formatted))
        return if (isRealName) {
            NotificationDisplay(cleanName, formatted)
        } else if (formatted.isNotBlank()) {
            NotificationDisplay(formatted, "")
        } else if (cleanName.isNotBlank() && !looksLikeSipUri(cleanName) &&
            !isPlaceholderLabel(cleanName)
        ) {
            NotificationDisplay(cleanName, "")
        } else {
            NotificationDisplay("", "")
        }
    }

    /**
     * Display name from the network-provided identity headers of an
     * incoming INVITE — P-Asserted-Identity and Remote-Party-ID (the
     * CNAP name: the name the caller's operator holds for the number).
     * Returns the quoted display name, or null when neither header
     * carries one. A header without a display name (bare URI), or a
     * call marked private (Privacy: id/header/user), yields null — the
     * caller then falls back to the From name / formatted number.
     * The name only appears if the SIP provider actually sends it;
     * Alliance currently sends no name at all, so this returns null
     * for those calls and nothing is faked.
     */
    fun extractNetworkDisplayName(rawSipMessage: String?): String? {
        if (rawSipMessage.isNullOrBlank()) return null
        // Unfold continuation lines, then scan headers.
        val lines = rawSipMessage.split("\r\n", "\n")
        val unfolded = mutableListOf<String>()
        for (line in lines) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && unfolded.isNotEmpty()) {
                unfolded[unfolded.lastIndex] = unfolded.last() + " " + line.trim()
            } else {
                unfolded.add(line)
            }
        }
        // Privacy: id/header/user means the caller asked for the
        // identity to be withheld — do not show a network name.
        val privacyRestricted = unfolded.any { line ->
            val lower = line.lowercase()
            lower.startsWith("privacy:") &&
                ("id" in lower || "header" in lower || "user" in lower)
        }
        if (privacyRestricted) return null
        for (header in listOf("p-asserted-identity:", "remote-party-id:")) {
            val line = unfolded.firstOrNull { it.lowercase().startsWith(header) } ?: continue
            val value = line.substringAfter(":", "").trim()
            if (value.isEmpty()) continue
            val name = extractEmbeddedName(value)
            // A placeholder CNAP name ("Anonymous") is no name: keep
            // looking (Remote-Party-ID), else fall back to From.
            if (!name.isNullOrBlank() && !looksLikeSipUri(name) &&
                !isPlaceholderLabel(name)
            ) return name
        }
        return null
    }

    /**
     * Builds a clean display identity without duplicating labels.
     */
    fun buildIdentity(
        rawName: String?,
        rawNumberOrUri: String,
        accountName: String? = null,
        resolvedContactName: String? = null,
        // Network-provided display name (CNAP): P-Asserted-Identity /
        // Remote-Party-ID from the INVITE, when the provider sends one.
        networkDisplayName: String? = null
    ): CallerIdentity {
        val extractedUser = extractUserOrNumber(rawNumberOrUri)
        // A placeholder user part (sip:anonymous@…) is no number:
        // it must not become the primary line or a duplicate
        // secondary line under a placeholder name.
        val formattedNumber = formatDisplayNumber(extractedUser)
            .let { if (isPlaceholderLabel(it)) "" else it }

        // The embedded name may sit in the URI ("\"Samim Mandal\" <sip:...>")
        // OR in the contact header itself — try both, and never accept a
        // URI-looking string as a name (see looksLikeSipUri).
        val embeddedName = extractEmbeddedName(rawNumberOrUri)
            ?: rawName?.let { extractEmbeddedName(it) }
            ?: rawName?.trim()?.takeIf { it.isNotBlank() && !looksLikeSipUri(it) }
        // Precedence (CNAP rules): saved contact name first, then the
        // network-provided display name (P-Asserted-Identity /
        // Remote-Party-ID), then the From display name, then the
        // formatted +91 number. A placeholder label at any level is
        // not a name and falls through to the next level (see
        // isPlaceholderLabel for why the contact level is included).
        val nameCandidate = resolvedContactName?.trim()
            ?.takeIf {
                it.isNotBlank() && !looksLikeSipUri(it) && !isPlaceholderLabel(it) &&
                    !isNumberAsName(it, formattedNumber, extractedUser)
            }
            ?: networkDisplayName?.trim()
                ?.takeIf {
                    it.isNotBlank() && !looksLikeSipUri(it) && !isPlaceholderLabel(it) &&
                        !isNumberAsName(it, formattedNumber, extractedUser)
                }
            ?: embeddedName?.takeIf { candidate ->
                val stripped = candidate.trim().trim('"', '\'', '<', '>', ' ')
                stripped.isNotBlank() && !isPlaceholderLabel(stripped) &&
                    !isNumberAsName(stripped, formattedNumber, extractedUser) &&
                    !looksLikeSipUri(candidate)
            }

        val isKnown = resolvedContactName != null && resolvedContactName.isNotBlank()

        val primaryName = if (!nameCandidate.isNullOrBlank()) {
            nameCandidate
        } else {
            formattedNumber.ifBlank {
                extractedUser.takeUnless { isPlaceholderLabel(it) }
                    ?.ifBlank { "Unknown Caller" } ?: "Unknown Caller"
            }
        }

        // Secondary line: only the formatted number, and only when the
        // primary line is a real name. An unsaved caller shows ONLY the
        // number (the primary line already is the number) — no domain,
        // no URI, no duplicate second line.
        val secondaryLine = if (!nameCandidate.isNullOrBlank() && formattedNumber != primaryName) {
            formattedNumber
        } else {
            ""
        }

        val via = accountName?.takeIf { it.isNotBlank() }

        return CallerIdentity(
            displayName = primaryName,
            displayNumber = secondaryLine,
            rawUri = rawNumberOrUri,
            accountOrVia = via,
            isKnownContact = isKnown,
            avatarColorHex = getAvatarColor(primaryName)
        )
    }

    fun getAvatarColor(seed: String): String =
        // floorMod inside SafeColor: abs(Int.MIN_VALUE) stayed
        // negative and made the palette index negative (audit m-15).
        SafeColor.avatarColorFor(seed)
}
