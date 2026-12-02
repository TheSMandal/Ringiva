package app.netlify.ringiva.data

import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity

/**
 * Vivo-style dialer live search (v1.1.12): while the user types digits
 * on the dial pad, matches from contacts + call history appear above
 * the keypad — the same as Vivo's stock dialler (his screenshot
 * 1000203087: typing "80012" shows Abu Sufian G 8001274049, Amazon
 * Prime 180012009011, Nahid +918001228794, 18001200300).
 *
 * Matching is twofold, like Vivo:
 *  (a) digit-substring on the phone number — digits only, matched
 *      anywhere in the number ("80012" matches inside "180012009011");
 *  (b) T9 name matching — the typed digits are read as keypad letters
 *      (2=ABC, 3=DEF, 4=GHI, 5=JKL, 6=MNO, 7=PQRS, 8=TUV, 9=WXYZ)
 *      and matched against the contact / caller name.
 *
 * Pure Kotlin (no Android framework): the matching and the highlight
 * ranges are computed here and unit-tested; the UI only renders them.
 * All ranges are INCLUSIVE IntRanges over the exact display string
 * they belong to (displayName / displayNumber).
 */
object DialSearch {

    /** Max rows shown in the live list above the keypad. */
    const val MAX_RESULTS = 8

    /** One live-search hit: everything the row needs to render + dial. */
    data class Result(
        /** Main line: saved name, or the formatted number when unsaved. */
        val displayName: String,
        /** Green highlight ranges over displayName (T9 letters, or the
         *  matched digits when the main line IS the number). */
        val nameHighlight: List<IntRange>,
        /** Second line: formatted number for saved callers, "" when
         *  unsaved (the number is already the main line). */
        val displayNumber: String,
        /** Green highlight ranges over displayNumber (matched digits). */
        val numberHighlight: List<IntRange>,
        /** Number string to hand to makeCall (stored form, e.g.
         *  "+91 97756 63225" — makeCall strips display formatting). */
        val dialNumber: String,
        /** Real name for makeCall, "" when unsaved: a number must NEVER
         *  be passed as the name (v1.1.10 digit-guard). */
        val callName: String,
        val isContact: Boolean,
        /** Recents only (0 for contacts): most-recent-first ordering. */
        val timestamp: Long,
        /** Recents only: Incoming / Outgoing / Missed / ... */
        val callType: String?,
        /** Unsaved only: "West Bengal, India" when the series maps to
         *  one circle, null otherwise (never guessed). */
        val stateLine: String?
    )

    // T9 keypad letters (1 and 0 carry no letters).
    private val LETTER_TO_T9_DIGIT: Map<Char, Char> = buildMap {
        for ((digit, letters) in mapOf(
            '2' to "ABC", '3' to "DEF", '4' to "GHI", '5' to "JKL",
            '6' to "MNO", '7' to "PQRS", '8' to "TUV", '9' to "WXYZ"
        )) {
            for (letter in letters) put(letter, digit)
        }
    }

    /** Digits only — spaces, '+', '-', brackets and letters dropped. */
    fun digitsOf(s: String): String = s.filter { it.isDigit() }

    /**
     * T9 digit sequence for a name, plus the original char index of
     * each digit (non-letters are skipped, so the map lets the UI
     * highlight the exact matched letters in the original name).
     */
    fun t9DigitsOfName(name: String): Pair<String, List<Int>> {
        val digits = StringBuilder()
        val indexes = mutableListOf<Int>()
        name.forEachIndexed { index, ch ->
            val digit = LETTER_TO_T9_DIGIT[ch.uppercaseChar()]
            if (digit != null) {
                digits.append(digit)
                indexes.add(index)
            }
        }
        return digits.toString() to indexes
    }

    /** First occurrence of [queryDigits] inside [digits], or null. */
    fun findDigitRange(digits: String, queryDigits: String): IntRange? {
        if (queryDigits.isEmpty()) return null
        val start = digits.indexOf(queryDigits)
        return if (start < 0) null else start until start + queryDigits.length
    }

    /**
     * Map a range over a digit string onto ranges over a display
     * string that shows the same digits with formatting ("+91 97756
     * 63225"). Only digit characters are highlighted; spaces and '+'
     * inside the span stay plain (they are not part of the match).
     */
    fun mapDigitRangeToDisplay(display: String, digitRange: IntRange): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var digitIndex = 0
        var runStart: Int? = null
        var runLast = -1
        for (i in display.indices) {
            val isMatchDigit = display[i].isDigit() && digitIndex in digitRange
            if (display[i].isDigit()) digitIndex++
            if (isMatchDigit) {
                if (runStart == null) runStart = i
                runLast = i
            } else if (runStart != null) {
                ranges.add(runStart..runLast)
                runStart = null
            }
        }
        if (runStart != null) ranges.add(runStart..runLast)
        return ranges
    }

    /** Group sorted char indexes into contiguous inclusive ranges. */
    private fun groupContiguous(indexes: List<Int>): List<IntRange> {
        if (indexes.isEmpty()) return emptyList()
        val sorted = indexes.sorted()
        val ranges = mutableListOf<IntRange>()
        var start = sorted[0]
        var last = sorted[0]
        for (i in 1 until sorted.size) {
            if (sorted[i] == last + 1) {
                last = sorted[i]
            } else {
                ranges.add(start..last)
                start = sorted[i]
                last = sorted[i]
            }
        }
        ranges.add(start..last)
        return ranges
    }

    /** T9 highlight ranges over [name] for [queryDigits], or empty.
     *  0 and 1 carry no letters, so a query containing them can never
     *  match a name — only the number match applies then. */
    fun t9NameHighlight(name: String, queryDigits: String): List<IntRange> {
        if (queryDigits.isEmpty() || queryDigits.any { it !in '2'..'9' }) return emptyList()
        val (nameDigits, indexes) = t9DigitsOfName(name)
        val start = nameDigits.indexOf(queryDigits)
        if (start < 0) return emptyList()
        return groupContiguous(indexes.subList(start, start + queryDigits.length))
    }

    /**
     * Live matches for [query] (the dial field text): saved contacts
     * first (DB order), then call history most-recent first (the flow
     * arrives timestamp DESC), each number once — a history row whose
     * number is already shown as a contact is dropped. A contact that
     * matches on either of its numbers is shown once, on the first
     * matching number.
     */
    fun findMatches(
        query: String,
        contacts: List<ContactEntity>,
        history: List<CallRecordEntity>,
        limit: Int = MAX_RESULTS
    ): List<Result> {
        val queryDigits = digitsOf(query)
        if (queryDigits.isEmpty()) return emptyList()
        val results = mutableListOf<Result>()
        val shownDigitKeys = mutableSetOf<String>()

        fun digitKey(digits: String): String =
            if (digits.length >= 10) digits.takeLast(10) else digits

        // --- Saved contacts first ---
        for (contact in contacts) {
            if (results.size >= limit) break
            val numbers = listOfNotNull(
                contact.primaryNumber.takeIf { it.isNotBlank() },
                contact.secondaryNumber?.takeIf { it.isNotBlank() }
            )
            for (number in numbers) {
                val digits = digitsOf(number)
                if (digits.isEmpty()) continue
                val digitRange = findDigitRange(digits, queryDigits)
                val formatted = SipUriUtils.formatDisplayNumber(number)
                val isRealName = contact.name.isNotBlank() &&
                    !SipUriUtils.looksLikeSipUri(contact.name) &&
                    !SipUriUtils.samePhoneNumber(contact.name, formatted)
                val nameHighlight = if (isRealName) t9NameHighlight(contact.name, queryDigits) else emptyList()
                if (digitRange == null && nameHighlight.isEmpty()) continue
                val key = digitKey(digits)
                if (key in shownDigitKeys) continue
                shownDigitKeys.add(key)
                val displayName = if (isRealName) contact.name.trim() else formatted
                val displayNumber = if (isRealName) formatted else ""
                val numberHighlight = if (isRealName && digitRange != null) {
                    mapDigitRangeToDisplay(formatted, digitRange)
                } else emptyList()
                val nameDigitHighlight = if (!isRealName && digitRange != null) {
                    mapDigitRangeToDisplay(displayName, digitRange)
                } else emptyList()
                results.add(
                    Result(
                        displayName = displayName,
                        nameHighlight = nameHighlight + nameDigitHighlight,
                        displayNumber = displayNumber,
                        numberHighlight = numberHighlight,
                        dialNumber = number,
                        callName = if (isRealName) contact.name.trim() else "",
                        isContact = true,
                        timestamp = 0L,
                        callType = null,
                        stateLine = null
                    )
                )
                break // one row per contact: the first matching number
            }
        }

        // --- Call history, most recent first (flow order is DESC) ---
        for (record in history) {
            if (results.size >= limit) break
            val rawNumber = record.callerNumber.ifBlank { record.sipUri }
            val user = SipUriUtils.extractUserOrNumber(rawNumber)
            val digits = digitsOf(user)
            if (digits.isEmpty()) continue
            val key = digitKey(digits)
            if (key in shownDigitKeys) continue
            val digitRange = findDigitRange(digits, queryDigits)
            val display = SipUriUtils.historyDisplay(record.callerName, record.callerNumber, record.sipUri)
            val isRealName = display.number.isNotBlank()
            val nameHighlight = if (isRealName) t9NameHighlight(display.name, queryDigits) else emptyList()
            if (digitRange == null && nameHighlight.isEmpty()) continue
            shownDigitKeys.add(key)
            val nameDigitHighlight = if (!isRealName && digitRange != null) {
                mapDigitRangeToDisplay(display.name, digitRange)
            } else emptyList()
            val numberHighlight = if (isRealName && digitRange != null) {
                mapDigitRangeToDisplay(display.number, digitRange)
            } else emptyList()
            results.add(
                Result(
                    displayName = display.name,
                    nameHighlight = nameHighlight + nameDigitHighlight,
                    displayNumber = display.number,
                    numberHighlight = numberHighlight,
                    dialNumber = rawNumber,
                    callName = if (isRealName) display.name else "",
                    isContact = false,
                    timestamp = record.timestamp,
                    callType = record.callType,
                    stateLine = if (!isRealName) TelecomCircle.stateLineForNumber(rawNumber) else null
                )
            )
        }
        return results
    }
}
