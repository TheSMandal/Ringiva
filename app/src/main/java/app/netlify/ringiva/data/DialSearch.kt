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
 *      and matched against the contact / caller name. Bengali-script
 *      names are transliterated to Latin first (see
 *      [BENGALI_TO_LATIN]), so রুমি matches 7864 ("rumi") exactly
 *      like a Latin-script "Rumi" (audit m-12).
 *
 * Pure Kotlin (no Android framework): the matching and the highlight
 * ranges are computed here and unit-tested; the UI only renders them.
 * All ranges are INCLUSIVE IntRanges over the exact display string
 * they belong to (displayName / displayNumber).
 */
object DialSearch {

    /** Max rows shown in the live list above the keypad. */
    const val MAX_RESULTS = 8

    /**
     * Max history rows kept in the live-search index (v1.1.27).
     * History retention itself is unbounded by recorded choice
     * (nothing is auto-deleted), but indexing every row ever
     * recorded made each rebuild — one per new call — grow without
     * bound. The index keeps the most recent rows (the DAO flow
     * arrives timestamp DESC, and the list shows at most
     * [MAX_RESULTS]); older calls remain in Recents, they simply
     * stop appearing in dial-pad live search.
     */
    const val MAX_HISTORY_ENTRIES = 2000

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

    /**
     * Bengali → Latin transliteration for T9 (audit m-12), keyed by
     * code point so the table is exact regardless of how an editor
     * would compose the glyphs. The Latin spelling is the one a user
     * writes for the name, then the ordinary T9 map applies:
     * রুমি → "rumi" → 7864, সামিম → "samim" → 72646,
     * হাপিজুল → "hapijul" → 4274585.
     *
     * Rules (deterministic, no dictionary):
     *  - A consonant emits only itself ("kh", "gh", "ch", "jh", "th",
     *    "dh", "bh", "sh", "ng" for the aspirates / ঙ); vowels come
     *    from independent vowel letters and dependent signs (matra).
     *    The inherent vowel of a bare consonant is NOT emitted, so a
     *    name whose Latin spelling writes that vowel mid-word
     *    (নজরুল "Nazrul" → here "njrul") only matches its
     *    consonant+matra skeleton — stated plainly, never guessed.
     *  - ঐ/ৈ → "oi", ঔ/ৌ → "ou" (pronunciation spelling:
     *    বৈশাখ "Boishakh"); ফ → "f" (ফারুক "Faruk"); য → "j"
     *    but য় → "y" (ইয়াসিন skeleton "iyasin", which contains
     *    "yasin" for T9);
     *    ড়/ঢ় → "r" (বাড়ি "bari", আষাঢ় "Ashar"); ং → "ng"
     *    (বাংলা "Bangla"); ঁ → "n" (চাঁদ "Chand"); ঃ → "h";
     *    ঞ/ণ → "n"; ৎ → "t"; ঋ/ৃ → "ri" (কৃষ্ণ "Krishna" skeleton
     *    "krishn").
     *  - Virama (্) emits nothing and joins the conjunct: ক্ষ →
     *    "ksh", ত্র → "tr". After a virama, য-ফলা is "y"
     *    (বিদ্যা "Bidya") and ব-ফলা is "w" (বিশ্ব "Bishw").
     *  - Decomposed spellings found in real contact lists are
     *    folded to the same result as the precomposed letter:
     *    ড+় = ড়, ঢ+় = ঢ়, য+় = য় (nukta rewrites the previous
     *    letter), ে+া = ো ("o"), ে+ৗ = ৌ ("ou").
     *  - Bengali digits ০-৯ emit their ASCII digit, so a name like
     *    "রুমি ২" carries a real 2 in its T9 sequence — including
     *    ০/১, which are matchable even though keypad keys 0/1
     *    carry no letters (v1.1.27; a Latin name's sequence never
     *    contains 0/1, so ASCII matching is unchanged).
     *  - A ZWJ (U+200D) is transparent: the য-ফলা spelling
     *    দ + ্ + ZWJ + য transliterates exactly like দ্য
     *    (v1.1.27). ZWNJ is not transparent — it explicitly breaks
     *    the conjunct, so the following য stays a full "j".
     */
    private val BENGALI_TO_LATIN: Map<Char, String> = mapOf(
        // Signs: ঁ ং ঃ
        '\u0981' to "n", '\u0982' to "ng", '\u0983' to "h",
        // Independent vowels: অ আ ই ঈ উ ঊ ঋ ঌ এ ঐ ও ঔ
        '\u0985' to "a", '\u0986' to "a", '\u0987' to "i", '\u0988' to "i",
        '\u0989' to "u", '\u098A' to "u", '\u098B' to "ri", '\u098C' to "li",
        '\u098F' to "e", '\u0990' to "oi", '\u0993' to "o", '\u0994' to "ou",
        // Consonants: ক খ গ ঘ ঙ চ ছ জ ঝ ঞ ট ঠ ড ঢ ণ ত থ দ ধ ন
        '\u0995' to "k", '\u0996' to "kh", '\u0997' to "g", '\u0998' to "gh", '\u0999' to "ng",
        '\u099A' to "ch", '\u099B' to "ch", '\u099C' to "j", '\u099D' to "jh", '\u099E' to "n",
        '\u099F' to "t", '\u09A0' to "th", '\u09A1' to "d", '\u09A2' to "dh", '\u09A3' to "n",
        '\u09A4' to "t", '\u09A5' to "th", '\u09A6' to "d", '\u09A7' to "dh", '\u09A8' to "n",
        // প ফ ব ভ ম য র ল শ ষ স হ
        '\u09AA' to "p", '\u09AB' to "f", '\u09AC' to "b", '\u09AD' to "bh", '\u09AE' to "m",
        '\u09AF' to "j", '\u09B0' to "r", '\u09B2' to "l",
        '\u09B6' to "sh", '\u09B7' to "sh", '\u09B8' to "s", '\u09B9' to "h",
        // Dependent vowel signs (matra): া ি ী ু ূ ৃ ৄ ে ৈ ো ৌ
        '\u09BE' to "a", '\u09BF' to "i", '\u09C0' to "i", '\u09C1' to "u", '\u09C2' to "u",
        '\u09C3' to "ri", '\u09C4' to "ri", '\u09C7' to "e", '\u09C8' to "oi",
        '\u09CB' to "o", '\u09CC' to "ou",
        // ৎ (khanda ta), ড় ঢ় য় (nukta letters, precomposed)
        '\u09CE' to "t", '\u09DC' to "r", '\u09DD' to "r", '\u09DF' to "y"
    )

    private const val BENGALI_VIRAMA = '\u09CD' // ্
    private const val BENGALI_NUKTA = '\u09BC' // ়
    private const val BENGALI_E_SIGN = '\u09C7' // ে
    private const val BENGALI_AA_SIGN = '\u09BE' // া
    private const val BENGALI_AU_LENGTH = '\u09D7' // ৗ

    /** Digits only — spaces, '+', '-', brackets and letters dropped. */
    fun digitsOf(s: String): String = s.filter { it.isDigit() }

    /**
     * T9 digit sequence for a name, plus the original char index of
     * each digit (non-letters are skipped, so the map lets the UI
     * highlight the exact matched letters in the original name).
     * Latin letters map exactly as before; Bengali letters go
     * through [BENGALI_TO_LATIN] first. A Bengali letter that
     * transliterates to several Latin letters ("kh") contributes
     * several digits, all indexed to that one original char.
     */
    fun t9DigitsOfName(name: String): Pair<String, List<Int>> {
        // Transliterated Latin letters (lowercase; Bengali digits as
        // ASCII digits), each with its original char index. Built as
        // lists so a following nukta / decomposed vowel sign can
        // rewrite the previous letter (see BENGALI_TO_LATIN rules).
        val letters = mutableListOf<Char>()
        val indexes = mutableListOf<Int>()
        fun emit(latin: String, index: Int) {
            for (letter in latin) {
                letters.add(letter)
                indexes.add(index)
            }
        }
        var prev: Char? = null
        name.forEachIndexed { index, ch ->
            // ZWJ joins without changing the letters: skip it
            // WITHOUT updating prev, so ্ + ZWJ + য still sees the
            // virama before য and emits য-ফলা "y" (v1.1.27).
            if (ch == '\u200D') return@forEachIndexed
            when {
                ch == BENGALI_VIRAMA -> Unit // joins conjunct, no letter
                ch == BENGALI_NUKTA -> {
                    // Decomposed ড়/ঢ়/য়: rewrite the previous letter
                    // (ড "d"→"r", ঢ "dh"→"r", য "j"→"y"). A nukta
                    // after anything else is ignored, like any other
                    // combining mark with no T9 meaning.
                    when (prev) {
                        '\u09A1', '\u09AF' -> if (letters.isNotEmpty()) {
                            letters[letters.lastIndex] =
                                if (prev == '\u09A1') 'r' else 'y'
                        }
                        '\u09A2' -> if (letters.size >= 2) {
                            letters.removeAt(letters.lastIndex)
                            indexes.removeAt(indexes.lastIndex)
                            letters[letters.lastIndex] = 'r'
                        }
                        else -> Unit
                    }
                }
                ch == BENGALI_AA_SIGN && prev == BENGALI_E_SIGN -> {
                    // Decomposed ো (ে+া): "e" becomes "o".
                    if (letters.isNotEmpty() && letters.last() == 'e') {
                        letters[letters.lastIndex] = 'o'
                    }
                }
                ch == BENGALI_AU_LENGTH && prev == BENGALI_E_SIGN -> {
                    // Decomposed ৌ (ে+ৗ): "e" becomes "ou".
                    if (letters.isNotEmpty() && letters.last() == 'e') {
                        letters[letters.lastIndex] = 'o'
                        emit("u", index)
                    }
                }
                ch in '\u09E6'..'\u09EF' -> emit(('0' + (ch - '\u09E6')).toString(), index)
                ch == '\u09AF' && prev == BENGALI_VIRAMA -> emit("y", index)
                ch == '\u09AC' && prev == BENGALI_VIRAMA -> emit("w", index)
                else -> {
                    val latin = BENGALI_TO_LATIN[ch]
                    if (latin != null) {
                        emit(latin, index)
                    } else if (LETTER_TO_T9_DIGIT.containsKey(ch.uppercaseChar())) {
                        emit(ch.lowercaseChar().toString(), index)
                    }
                    // Anything else (spaces, punctuation, other
                    // scripts) is skipped, exactly as before.
                }
            }
            prev = ch
        }
        val digits = StringBuilder()
        val digitIndexes = mutableListOf<Int>()
        for (i in letters.indices) {
            val letter = letters[i]
            val digit = LETTER_TO_T9_DIGIT[letter.uppercaseChar()]
                ?: letter.takeIf { it in '0'..'9' }
            if (digit != null) {
                digits.append(digit)
                digitIndexes.add(indexes[i])
            }
        }
        return digits.toString() to digitIndexes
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

    /** Group sorted char indexes into contiguous inclusive ranges.
     *  Duplicate indexes (one Bengali letter transliterating to
     *  several T9 digits, e.g. খ → "kh") merge into the same range. */
    private fun groupContiguous(indexes: List<Int>): List<IntRange> {
        if (indexes.isEmpty()) return emptyList()
        val sorted = indexes.sorted()
        val ranges = mutableListOf<IntRange>()
        var start = sorted[0]
        var last = sorted[0]
        for (i in 1 until sorted.size) {
            if (sorted[i] <= last + 1) {
                if (sorted[i] > last) last = sorted[i]
            } else {
                ranges.add(start..last)
                start = sorted[i]
                last = sorted[i]
            }
        }
        ranges.add(start..last)
        return ranges
    }

    /**
     * Expand highlight ranges so they never split a grapheme
     * (v1.1.27): a matched Bengali consonant highlights together
     * with its matra (ম in রুমি highlights মি, not ম alone), a
     * matched matra highlights its base consonant too, and a
     * conjunct (consonant + virama + consonant, incl. য-ফলা)
     * highlights as one cluster. ASCII names carry no combining
     * marks, so their ranges are unchanged.
     */
    fun expandToGraphemes(name: String, ranges: List<IntRange>): List<IntRange> {
        if (ranges.isEmpty() || name.isEmpty()) return ranges
        fun isCombining(ch: Char): Boolean {
            val type = Character.getType(ch)
            return type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
        }
        val expanded = ranges.map { range ->
            var start = range.first.coerceIn(name.indices)
            var end = range.last.coerceIn(name.indices)
            // Backwards: a range starting on a combining mark, or
            // on the second half of a conjunct, takes the whole
            // cluster with it.
            while (start > 0 &&
                (isCombining(name[start]) ||
                    name[start - 1] == BENGALI_VIRAMA ||
                    name[start - 1] == '\u200D')
            ) {
                start--
            }
            // Forwards: following combining marks (matra, nukta,
            // ং/ঁ/ঃ), a virama's conjunct consonant, and ZWJ joins
            // belong to the same cluster.
            while (end + 1 < name.length &&
                (isCombining(name[end + 1]) ||
                    name[end] == BENGALI_VIRAMA ||
                    name[end] == '\u200D' ||
                    name[end + 1] == '\u200D')
            ) {
                end++
            }
            start..end
        }.sortedBy { it.first }
        // Merge ranges the expansion made overlap or touch.
        val merged = mutableListOf<IntRange>()
        for (range in expanded) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                if (range.last > last.last) {
                    merged[merged.lastIndex] = last.first..range.last
                }
            } else {
                merged.add(range)
            }
        }
        return merged
    }

    /** T9 highlight ranges over [name] for [queryDigits], or empty.
     *  Keys 0/1 carry no letters, but a Bengali digit ০/১ in the
     *  name emits a real 0/1 into its sequence, so those queries
     *  can match such names (v1.1.27); Latin names never contain
     *  0/1 in their sequence, so nothing changes for them. */
    fun t9NameHighlight(name: String, queryDigits: String): List<IntRange> {
        if (queryDigits.isEmpty()) return emptyList()
        val (nameDigits, indexes) = t9DigitsOfName(name)
        val start = nameDigits.indexOf(queryDigits)
        if (start < 0) return emptyList()
        return expandToGraphemes(
            name,
            groupContiguous(indexes.subList(start, start + queryDigits.length))
        )
    }

    /**
     * Live matches for [query] (the dial field text): saved contacts
     * first (DB order), then call history most-recent first (the flow
     * arrives timestamp DESC), each number once — a history row whose
     * number is already shown as a contact is dropped, unless it
     * carries a different real name (shared number, audit m-12). A
     * contact that matches on either of its numbers is shown once,
     * on the first matching number.
     *
     * One-shot convenience: builds a throwaway [Index]. The dialpad
     * path must reuse a cached Index (see RingivaViewModel) so a
     * keystroke never re-derives digits/T9/formatting for the whole
     * contacts + history lists (audit m-12).
     */
    fun findMatches(
        query: String,
        contacts: List<ContactEntity>,
        history: List<CallRecordEntity>,
        limit: Int = MAX_RESULTS
    ): List<Result> = Index(contacts, history).findMatches(query, limit)

    /**
     * Precomputed live-search index over one contacts + history
     * snapshot. Rebuild only when the lists themselves change.
     *
     * Query semantics:
     *  - digits only: digit-substring + T9 name matching, as before;
     *  - query containing '*' or '#': symbol-sequence matching only —
     *    "*123" searches numbers containing "*123", never plain
     *    "123" (the old code stripped the symbols and matched the
     *    digits anywhere). No T9 for symbol queries.
     */
    class Index(
        contacts: List<ContactEntity>,
        history: List<CallRecordEntity>
    ) {
        private data class ContactEntry(
            val contact: ContactEntity,
            val numbers: List<NumberEntry>,
            val isRealName: Boolean,
            /** Trimmed name exactly as displayed; T9 indexes are
             *  computed over THIS string, so highlights land on the
             *  displayed letters (v1.1.27 — they used to be computed
             *  over the untrimmed stored name and shifted by any
             *  leading spaces). */
            val displayName: String,
            val t9Digits: String,
            val t9Indexes: List<Int>
        )

        private data class NumberEntry(
            val number: String,
            val digits: String,
            val symbols: String,
            val formatted: String
        )

        private data class HistoryEntry(
            val record: CallRecordEntity,
            val dialNumber: String,
            val digits: String,
            val symbols: String,
            val display: SipUriUtils.HistoryDisplay,
            val isRealName: Boolean,
            val t9Digits: String,
            val t9Indexes: List<Int>
        )

        private val contactEntries: List<ContactEntry> = contacts.map { contact ->
            val numbers = listOfNotNull(
                contact.primaryNumber.takeIf { it.isNotBlank() },
                contact.secondaryNumber?.takeIf { it.isNotBlank() }
            ).map { number ->
                NumberEntry(
                    number = number,
                    digits = digitsOf(number),
                    symbols = symbolsOf(number),
                    formatted = SipUriUtils.formatDisplayNumber(number)
                )
            }
            val firstFormatted = numbers.firstOrNull()?.formatted ?: ""
            val displayName = contact.name.trim()
            val isRealName = displayName.isNotBlank() &&
                !SipUriUtils.looksLikeSipUri(displayName) &&
                !SipUriUtils.samePhoneNumber(displayName, firstFormatted)
            val (t9Digits, t9Indexes) =
                if (isRealName) t9DigitsOfName(displayName) else "" to emptyList()
            ContactEntry(
                contact, numbers, isRealName, displayName, t9Digits, t9Indexes
            )
        }

        // Bounded index (v1.1.27): most recent rows only — see
        // MAX_HISTORY_ENTRIES. History itself is never deleted.
        private val historyEntries: List<HistoryEntry> =
            history.take(MAX_HISTORY_ENTRIES).map { record ->
            val rawNumber = record.callerNumber.ifBlank { record.sipUri }
            val user = SipUriUtils.extractUserOrNumber(rawNumber)
            // Dial the user/number part, never a raw SIP URI
            // (audit m-12: history used to dial callerNumber/sipUri
            // verbatim, URI and all).
            val dialNumber = if (rawNumber.contains("@") ||
                rawNumber.startsWith("sip:", ignoreCase = true) ||
                rawNumber.startsWith("sips:", ignoreCase = true)
            ) {
                user
            } else {
                rawNumber
            }
            val display = SipUriUtils.historyDisplay(
                record.callerName, record.callerNumber, record.sipUri
            )
            val isRealName = display.number.isNotBlank()
            val (t9Digits, t9Indexes) =
                if (isRealName) t9DigitsOfName(display.name) else "" to emptyList()
            HistoryEntry(
                record = record,
                dialNumber = dialNumber,
                digits = digitsOf(user),
                symbols = symbolsOf(user),
                display = display,
                isRealName = isRealName,
                t9Digits = t9Digits,
                t9Indexes = t9Indexes
            )
        }

        fun findMatches(query: String, limit: Int = MAX_RESULTS): List<Result> {
            val symbolQuery = query.filter { it.isDigit() || it == '*' || it == '#' }
            if (symbolQuery.isEmpty()) return emptyList()
            val hasSymbols = symbolQuery.any { it == '*' || it == '#' }
            val queryDigits = digitsOf(query)
            if (!hasSymbols && queryDigits.isEmpty()) return emptyList()

            val results = mutableListOf<Result>()
            // canonical key -> shown real name ("" when unsaved)
            val shown = mutableMapOf<String, String>()

            fun digitKey(digits: String): String =
                if (digits.length >= 10) digits.takeLast(10) else digits

            fun t9Highlight(
                displayName: String,
                t9Digits: String,
                t9Indexes: List<Int>
            ): List<IntRange> {
                // No 0/1 rejection (v1.1.27): Bengali ০/১ in a
                // name emit real 0/1 digits and must be matchable;
                // Latin sequences never contain them.
                if (hasSymbols || queryDigits.isEmpty()) {
                    return emptyList()
                }
                val start = t9Digits.indexOf(queryDigits)
                if (start < 0) return emptyList()
                return expandToGraphemes(
                    displayName,
                    groupContiguous(
                        t9Indexes.subList(start, start + queryDigits.length)
                    )
                )
            }

            // --- Saved contacts first ---
            for (entry in contactEntries) {
                if (results.size >= limit) break
                for (number in entry.numbers) {
                    if (number.digits.isEmpty() && number.symbols.isEmpty()) continue
                    val digitRange = if (hasSymbols) {
                        findDigitRange(number.symbols, symbolQuery)
                    } else {
                        findDigitRange(number.digits, queryDigits)
                    }
                    val nameHighlight = if (entry.isRealName) {
                        t9Highlight(entry.displayName, entry.t9Digits, entry.t9Indexes)
                    } else {
                        emptyList()
                    }
                    if (digitRange == null && nameHighlight.isEmpty()) continue
                    val key = digitKey(number.digits)
                    if (key in shown) continue
                    val displayName =
                        if (entry.isRealName) entry.displayName else number.formatted
                    shown[key] = if (entry.isRealName) displayName else ""
                    val displayNumber =
                        if (entry.isRealName) number.formatted else ""
                    val numberHighlight = if (entry.isRealName && digitRange != null) {
                        mapRangeToDisplay(number.formatted, digitRange, hasSymbols)
                    } else {
                        emptyList()
                    }
                    val nameDigitHighlight = if (!entry.isRealName && digitRange != null) {
                        mapRangeToDisplay(displayName, digitRange, hasSymbols)
                    } else {
                        emptyList()
                    }
                    results.add(
                        Result(
                            displayName = displayName,
                            nameHighlight = nameHighlight + nameDigitHighlight,
                            displayNumber = displayNumber,
                            numberHighlight = numberHighlight,
                            dialNumber = number.number,
                            callName = if (entry.isRealName) entry.displayName else "",
                            isContact = true,
                            timestamp = 0L,
                            callType = null,
                            stateLine = null
                        )
                    )
                    break // one row per contact: first matching number
                }
            }

            // --- Call history, most recent first ---
            for (entry in historyEntries) {
                if (results.size >= limit) break
                if (entry.digits.isEmpty() && entry.symbols.isEmpty()) continue
                val key = digitKey(entry.digits)
                val shownName = shown[key]
                if (shownName != null) {
                    // Same canonical number already shown: drop the
                    // history row unless it carries a DIFFERENT real
                    // name (two people sharing a number, or a
                    // different-country same-suffix caller).
                    val historyName =
                        if (entry.isRealName) entry.display.name else ""
                    if (historyName.isBlank() || historyName == shownName) {
                        continue
                    }
                }
                val digitRange = if (hasSymbols) {
                    findDigitRange(entry.symbols, symbolQuery)
                } else {
                    findDigitRange(entry.digits, queryDigits)
                }
                val nameHighlight = if (entry.isRealName) {
                    t9Highlight(entry.display.name, entry.t9Digits, entry.t9Indexes)
                } else {
                    emptyList()
                }
                if (digitRange == null && nameHighlight.isEmpty()) continue
                shown[key] = if (entry.isRealName) entry.display.name else ""
                val nameDigitHighlight = if (!entry.isRealName && digitRange != null) {
                    mapRangeToDisplay(entry.display.name, digitRange, hasSymbols)
                } else {
                    emptyList()
                }
                val numberHighlight = if (entry.isRealName && digitRange != null) {
                    mapRangeToDisplay(entry.display.number, digitRange, hasSymbols)
                } else {
                    emptyList()
                }
                results.add(
                    Result(
                        displayName = entry.display.name,
                        nameHighlight = nameHighlight + nameDigitHighlight,
                        displayNumber = entry.display.number,
                        numberHighlight = numberHighlight,
                        dialNumber = entry.dialNumber,
                        callName = if (entry.isRealName) entry.display.name else "",
                        isContact = false,
                        timestamp = entry.record.timestamp,
                        callType = entry.record.callType,
                        stateLine = if (!entry.isRealName) {
                            TelecomCircle.stateLineForNumber(entry.dialNumber)
                        } else {
                            null
                        }
                    )
                )
            }
            return results
        }
    }

    /** Highlight mapping for digit ranges, or symbol ranges when
     *  the query carried '*'/'#' (range indexes then count symbols,
     *  not just digits). */
    fun mapRangeToDisplay(
        display: String,
        range: IntRange,
        symbolRange: Boolean
    ): List<IntRange> {
        if (!symbolRange) return mapDigitRangeToDisplay(display, range)
        val ranges = mutableListOf<IntRange>()
        var symbolIndex = 0
        var runStart: Int? = null
        var runLast = -1
        for (i in display.indices) {
            val ch = display[i]
            val isSymbol = ch.isDigit() || ch == '*' || ch == '#'
            val isMatch = isSymbol && symbolIndex in range
            if (isSymbol) symbolIndex++
            if (isMatch) {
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

    /** Digits plus '*'/'#' — the diallable symbol sequence. */
    fun symbolsOf(s: String): String =
        s.filter { it.isDigit() || it == '*' || it == '#' }
}
