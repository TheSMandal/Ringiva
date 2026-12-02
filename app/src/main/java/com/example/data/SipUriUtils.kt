package com.example.data

import android.telephony.PhoneNumberUtils
import java.util.Locale

/**
 * Robust SIP URI and Phone Number parser and formatter for VoiPhone.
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
     * Builds a clean display identity without duplicating labels.
     */
    fun buildIdentity(
        rawName: String?,
        rawNumberOrUri: String,
        accountName: String? = null,
        resolvedContactName: String? = null
    ): CallerIdentity {
        val extractedUser = extractUserOrNumber(rawNumberOrUri)
        val formattedNumber = formatDisplayNumber(extractedUser)
        val domain = extractDomain(rawNumberOrUri)

        val embeddedName = extractEmbeddedName(rawNumberOrUri) ?: rawName?.trim()?.takeIf { it.isNotBlank() }
        val nameCandidate = resolvedContactName?.trim()?.takeIf { it.isNotBlank() }
            ?: embeddedName?.takeIf { it != extractedUser && it != rawNumberOrUri && !it.startsWith("sip:", ignoreCase = true) }

        val isKnown = resolvedContactName != null && resolvedContactName.isNotBlank()

        val primaryName = if (!nameCandidate.isNullOrBlank()) {
            nameCandidate
        } else {
            formattedNumber.ifBlank { extractedUser.ifBlank { "Unknown Caller" } }
        }

        // Secondary line: Only show formatted number if primary is a distinct name
        val secondaryLine = if (!nameCandidate.isNullOrBlank() && formattedNumber != primaryName) {
            formattedNumber
        } else if (domain != null) {
            domain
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

    fun getAvatarColor(seed: String): String {
        val colors = listOf(
            "#5CB82A", "#3B82F6", "#8B5CF6", "#EC4899",
            "#F59E0B", "#10B981", "#06B6D4", "#6366F1"
        )
        val hash = kotlin.math.abs(seed.hashCode())
        return colors[hash % colors.size]
    }
}
