package app.netlify.ringiva.data

/**
 * Immutable caller-ID index (v1.1.25, audit R-07 + m-13). Pure Kotlin,
 * no Android imports: unit-tested on the JVM.
 *
 * Fixes over the old ConcurrentHashMap cache in CallerIdResolver:
 *  - Build-then-swap: a whole index is built off to the side and the
 *    resolver swaps one volatile reference, so a lookup on the PJSIP
 *    thread never sees a half-cleared / half-refilled cache.
 *  - Unique-only suffix matching: when two different contacts share a
 *    last-10 / last-7 / full-digit key, that key resolves to NOBODY
 *    instead of whichever contact happened to be indexed first. A
 *    shared family number must not name (or favourite-exception) the
 *    wrong person. [anyFavoriteMatch] still answers the DND question
 *    honestly for shared numbers.
 *  - Last-7 is only consulted for local-form queries (7–9 digits);
 *    a full international number that missed last-10 must not fall
 *    through to a same-suffix stranger in another country.
 *  - No linear PhoneNumberUtils.compare scan (order-dependent, and
 *    it could name a contact the strict rules would not).
 */
class CallerIdIndex(entries: List<Entry>) {

    data class Entry(
        val id: Long,
        val name: String,
        val primaryNumber: String,
        val secondaryNumber: String? = null,
        val sipUri: String? = null,
        val isFavorite: Boolean = false
    )

    val entries: List<Entry> = entries.toList()
    val size: Int get() = entries.size

    // Value null = key is ambiguous (more than one distinct contact).
    private val byFullDigits: Map<String, Entry?>
    private val byLast10: Map<String, Entry?>
    private val byLast7: Map<String, Entry?>
    private val bySipUri: Map<String, Entry?>

    // Precomputed dialpad search fields (audit m-12: no per-keystroke
    // re-derivation of digits / lower-cased names).
    private data class DialFields(
        val entry: Entry,
        val primaryDigits: String,
        val secondaryDigits: String,
        val nameLower: String
    )
    private val dialFields: List<DialFields>

    init {
        val full = mutableMapOf<String, Entry?>()
        val last10 = mutableMapOf<String, Entry?>()
        val last7 = mutableMapOf<String, Entry?>()
        val sip = mutableMapOf<String, Entry?>()

        fun putUnique(map: MutableMap<String, Entry?>, key: String, entry: Entry) {
            if (key.isEmpty()) return
            if (!map.containsKey(key)) {
                map[key] = entry
            } else if (map[key]?.id != entry.id) {
                map[key] = null // ambiguous: resolves to nobody
            }
        }

        fun indexNumber(raw: String, entry: Entry) {
            val digits = raw.filter { it.isDigit() }
            if (digits.length < 7) return
            putUnique(full, digits, entry)
            putUnique(last7, digits.takeLast(7), entry)
            if (digits.length >= 10) putUnique(last10, digits.takeLast(10), entry)
        }

        for (entry in entries) {
            indexNumber(entry.primaryNumber, entry)
            entry.secondaryNumber?.takeIf { it.isNotBlank() }
                ?.let { indexNumber(it, entry) }
            entry.sipUri?.takeIf { it.isNotBlank() }?.let { uri ->
                putUnique(sip, PhoneCanonical.canonicalSipUri(uri), entry)
                val user = PhoneCanonical.userPart(uri)
                if (user.isNotBlank()) indexNumber(user, entry)
            }
        }
        byFullDigits = full
        byLast10 = last10
        byLast7 = last7
        bySipUri = sip
        dialFields = entries.map { entry ->
            DialFields(
                entry = entry,
                primaryDigits = entry.primaryNumber.filter { it.isDigit() },
                secondaryDigits = entry.secondaryNumber
                    ?.filter { it.isDigit() } ?: "",
                nameLower = entry.name.lowercase()
            )
        }
    }

    /**
     * Incoming-call resolution: complete network CLIP only. Exact
     * digits, then unique last-10, then (local form only) unique
     * last-7. Ambiguous keys return null — never a guessed person.
     */
    fun resolve(rawInput: String?): Entry? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()
        bySipUri[PhoneCanonical.canonicalSipUri(trimmed)]?.let { return it }

        val digits = PhoneCanonical.digits(trimmed)
        if (digits.isEmpty()) return null
        byFullDigits[digits]?.let { return it }
        if (digits.length >= 10) {
            byLast10[digits.takeLast(10)]?.let { return it }
        } else if (digits.length >= 7) {
            byLast7[digits.takeLast(7)]?.let { return it }
        }
        // National-trunk form of a full number ("0" + 10 digits).
        if (digits.startsWith("0") && digits.length == 11) {
            byLast10[digits.takeLast(10)]?.let { return it }
        }
        return null
    }

    /**
     * STRICT same-number match for the OUTGOING call target (v1.1.19
     * rule, unchanged): a typed partial dial ("9775") must never
     * resolve to the contact saved as "9775675823". Exact digits, or
     * both sides >= 10 digits with equal unique last-10, or one
     * leading trunk '0' stripped. SIP URI only by exact user@domain.
     */
    fun resolveExact(rawInput: String?): Entry? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()
        val canonicalUri = PhoneCanonical.canonicalSipUri(trimmed)
        if (canonicalUri.contains("@")) {
            return bySipUri[canonicalUri]
        }
        val digits = PhoneCanonical.digits(trimmed)
        if (digits.isEmpty()) return null
        byFullDigits[digits]?.let { return it }
        if (digits.length >= 10) {
            byLast10[digits.takeLast(10)]?.let { return it }
        }
        if (digits.startsWith("0") && digits.length > 1) {
            val stripped = digits.removePrefix("0")
            byFullDigits[stripped]?.let { return it }
            if (stripped.length >= 10) {
                byLast10[stripped.takeLast(10)]?.let { return it }
            }
        }
        return null
    }

    /**
     * DND favourite exception for shared numbers: true when ANY
     * contact matching this caller canonically is a Ringiva
     * favourite, even when the number itself is ambiguous for naming.
     */
    fun anyFavoriteMatch(rawInput: String?): Boolean {
        if (rawInput.isNullOrBlank()) return false
        resolve(rawInput)?.let { return it.isFavorite }
        val key = PhoneCanonical.canonicalKey(rawInput)
        if (key.isEmpty()) return false
        return entries.any { entry ->
            entry.isFavorite && (
                PhoneCanonical.canonicalKey(entry.primaryNumber) == key ||
                    (!entry.secondaryNumber.isNullOrBlank() &&
                        PhoneCanonical.canonicalKey(entry.secondaryNumber) == key)
                )
        }
    }

    /** Dialpad substring matching over precomputed fields. */
    fun findMatchesForDialpad(query: String, limit: Int = 3): List<Entry> {
        if (query.isBlank()) return emptyList()
        val queryDigits = query.filter { it.isDigit() }
        val queryLower = query.lowercase()
        val out = mutableListOf<Entry>()
        for (fields in dialFields) {
            if (out.size >= limit) break
            val hit = fields.nameLower.contains(queryLower) ||
                (queryDigits.isNotEmpty() &&
                    (fields.primaryDigits.contains(queryDigits) ||
                        fields.secondaryDigits.contains(queryDigits)))
            if (hit) out.add(fields.entry)
        }
        return out
    }
}
