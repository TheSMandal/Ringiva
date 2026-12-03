package app.netlify.ringiva.data

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.sip.SipLogger
import java.util.concurrent.ConcurrentHashMap

/**
 * High-performance, thread-safe Caller ID matching service.
 * Supports normalization, international dial prefixes, country codes (+91, +1, +44, etc.),
 * national trunk prefixes (0), and SIP URI matching.
 * Provides instant O(1) in-memory resolution for SIP signaling threads and dialpad typing,
 * with graceful fallback to Android Contacts Provider.
 */
class CallerIdResolver private constructor(private val appContext: Context?) {

    private val contactsByLast10 = ConcurrentHashMap<String, ContactEntity>()
    private val contactsByLast7 = ConcurrentHashMap<String, ContactEntity>()
    private val contactsByFullDigits = ConcurrentHashMap<String, ContactEntity>()
    private val contactsBySipUri = ConcurrentHashMap<String, ContactEntity>()
    @Volatile private var cachedContactsList: List<ContactEntity> = emptyList()

    companion object {
        private const val TAG = "CallerIdResolver"

        @Volatile
        private var INSTANCE: CallerIdResolver? = null

        fun getInstance(context: Context): CallerIdResolver {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: CallerIdResolver(context.applicationContext).also { INSTANCE = it }
            }
        }

        /**
         * Test-only: a resolver with no Android context. Only the
         * in-memory index lookups are valid on it (resolveExact,
         * validatedCallName, findMatchesForDialpad) — the device
         * lookup and PhoneNumberUtils.compare paths need a real
         * context and must not be used. Production always goes
         * through getInstance(), so appContext is never null there.
         */
        fun forTest(): CallerIdResolver = CallerIdResolver(null)
    }

    /**
     * Updates in-memory lookup indices whenever contacts change or sync.
     */
    fun updateCache(contacts: List<ContactEntity>) {
        cachedContactsList = contacts
        contactsByLast10.clear()
        contactsByLast7.clear()
        contactsByFullDigits.clear()
        contactsBySipUri.clear()

        for (contact in contacts) {
            indexNumber(contact.primaryNumber, contact)
            if (!contact.secondaryNumber.isNullOrBlank()) {
                indexNumber(contact.secondaryNumber, contact)
            }
            if (!contact.sipUri.isNullOrBlank()) {
                val cleanUri = contact.sipUri.trim().lowercase().removePrefix("sip:").removePrefix("sips:")
                contactsBySipUri[cleanUri] = contact
                val user = cleanUri.substringBefore("@")
                if (user.isNotBlank()) {
                    indexNumber(user, contact)
                }
            }
        }
        SipLogger.log(TAG, "Indexed ${contacts.size} contacts for instant Caller ID resolution", false)
    }

    private fun indexNumber(raw: String, contact: ContactEntity) {
        val digitsOnly = raw.filter { it.isDigit() }
        if (digitsOnly.length >= 7) {
            contactsByFullDigits[digitsOnly] = contact
            val last7 = digitsOnly.takeLast(7)
            contactsByLast7.putIfAbsent(last7, contact)

            if (digitsOnly.length >= 10) {
                val last10 = digitsOnly.takeLast(10)
                contactsByLast10.putIfAbsent(last10, contact)
            }
        }
    }

    /**
     * Instant in-memory contact resolution. Safe to call on any thread (including SIP worker thread).
     */
    fun resolve(rawInput: String?): ContactEntity? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()

        // 1. Check SIP URI index
        val cleanUri = trimmed.lowercase().removePrefix("sip:").removePrefix("sips:").substringBefore(";")
        contactsBySipUri[cleanUri]?.let { return it }

        val userPart = SipUriUtils.extractUserOrNumber(trimmed)
        if (userPart.isBlank()) return null

        val digits = userPart.filter { it.isDigit() }

        // 2. Exact full digit match
        if (digits.isNotEmpty()) {
            contactsByFullDigits[digits]?.let { return it }

            // 3. Last 10 digits match (standard mobile number length in India, US, etc.)
            if (digits.length >= 10) {
                val last10 = digits.takeLast(10)
                contactsByLast10[last10]?.let { return it }
            }

            // 4. Last 7 digits match (local landlines / shorter formats)
            if (digits.length >= 7) {
                val last7 = digits.takeLast(7)
                contactsByLast7[last7]?.let { return it }
            }
        }

        // 5. Linear scan with PhoneNumberUtils.compare for edge cases (e.g. extension/special rules)
        val candidate = cachedContactsList.firstOrNull { c ->
            isPhoneNumberMatch(userPart, c.primaryNumber) ||
            (!c.secondaryNumber.isNullOrBlank() && isPhoneNumberMatch(userPart, c.secondaryNumber))
        }
        if (candidate != null) return candidate

        return null
    }

    /**
     * FIX (1.1.19): STRICT same-number match, for the OUTGOING call target
     * only. `resolve()` is deliberately loose (substring-style last-7 and
     * PhoneNumberUtils.compare) because incoming CLIP is a complete number
     * from the network. A user-typed partial dial must NEVER resolve to a
     * contact: typing "9775" must not return the contact saved as
     * "9775675823". Rules: exact digit equality; or both sides >= 10 digits
     * with equal last 10 (national vs +country-code form); or one leading
     * national trunk '0' stripped. SIP URI only by exact user@domain.
     * Never substring, never last-7, never PhoneNumberUtils.compare.
     */
    fun resolveExact(rawInput: String?): ContactEntity? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()

        // 1. SIP URI: exact user@domain only.
        val cleanUri = trimmed.lowercase().removePrefix("sip:").removePrefix("sips:").substringBefore(";")
        if (cleanUri.contains("@")) {
            contactsBySipUri[cleanUri]?.let { return it }
            return null
        }

        val userPart = SipUriUtils.extractUserOrNumber(trimmed)
        if (userPart.isBlank()) return null
        val digits = userPart.filter { it.isDigit() }
        if (digits.isEmpty()) return null

        // 2. Exact digit equality.
        contactsByFullDigits[digits]?.let { return it }

        // 3. Both sides >= 10 digits with equal last 10
        // (national number vs +country-code form).
        if (digits.length >= 10) {
            contactsByLast10[digits.takeLast(10)]?.let { return it }
        }

        // 4. One leading national trunk '0' stripped.
        if (digits.startsWith("0") && digits.length > 1) {
            val stripped = digits.removePrefix("0")
            contactsByFullDigits[stripped]?.let { return it }
            if (stripped.length >= 10) {
                contactsByLast10[stripped.takeLast(10)]?.let { return it }
            }
        }

        return null
    }

    /**
     * FIX (1.1.19): the name that may be shown as the call target for
     * [numberOrUri]. A claimed name survives only when it is the exact
     * match's name; otherwise the exact match's name, else "". A partial
     * dial ("9775" vs saved "9775675823") resolves to no contact, so no
     * name is ever shown for it — even when the caller passed one in.
     */
    fun validatedCallName(numberOrUri: String, claimedName: String): String {
        val exact = resolveExact(numberOrUri) ?: return ""
        if (claimedName.isNotBlank() && exact.name == claimedName) return claimedName
        return exact.name
    }

    /**
     * Matches user input against contacts for Dialpad T9 and substring matching.
     */
    fun findMatchesForDialpad(query: String, limit: Int = 3): List<ContactEntity> {
        if (query.isBlank()) return emptyList()
        val cleanQuery = query.filter { it.isDigit() || it == '+' }
        val queryDigits = query.filter { it.isDigit() }

        return cachedContactsList.filter { contact ->
            val numDigits = contact.primaryNumber.filter { it.isDigit() }
            val secDigits = contact.secondaryNumber?.filter { it.isDigit() } ?: ""

            // Name match (case-insensitive)
            contact.name.contains(query, ignoreCase = true) ||
            // Digit sequence match (substring or suffix)
            (queryDigits.isNotEmpty() && numDigits.contains(queryDigits)) ||
            (queryDigits.isNotEmpty() && secDigits.contains(queryDigits)) ||
            // Full normalized phone match
            (cleanQuery.isNotEmpty() && contact.primaryNumber.contains(cleanQuery))
        }.take(limit)
    }

    private fun isPhoneNumberMatch(num1: String, num2: String): Boolean {
        if (num1 == num2) return true
        val d1 = num1.filter { it.isDigit() }
        val d2 = num2.filter { it.isDigit() }
        if (d1.isNotEmpty() && d1 == d2) return true
        if (d1.length >= 10 && d2.length >= 10 && d1.takeLast(10) == d2.takeLast(10)) return true
        return try {
            PhoneNumberUtils.compare(appContext, num1, num2)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Fallback async lookup in Android Contacts Provider (used if cache hasn't synced yet).
     */
    fun queryDevicePhoneLookup(number: String): ContactEntity? {
        val clean = SipUriUtils.extractUserOrNumber(number)
        if (clean.isBlank()) return null
        // Test-only resolvers (forTest()) have no context.
        val ctx = appContext ?: return null

        try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(clean))
            val projection = arrayOf(
                ContactsContract.PhoneLookup._ID,
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.NUMBER
            )
            ctx.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.NUMBER)
                    val idIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup._ID)

                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val num = if (numIdx >= 0) cursor.getString(numIdx) else clean
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L

                    if (!name.isNullOrBlank()) {
                        return ContactEntity(
                            id = 0,
                            name = name,
                            primaryNumber = num ?: clean,
                            isDeviceContact = true,
                            deviceContactId = id
                        )
                    }
                }
            }
        } catch (e: Throwable) {
            SipLogger.log(TAG, "queryDevicePhoneLookup error: ${e.message}", true)
        }
        return null
    }
}
