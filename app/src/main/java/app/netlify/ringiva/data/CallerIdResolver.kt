package app.netlify.ringiva.data

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.sip.SipLogger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Caller-ID resolution (v1.1.25, audit R-07 + m-13).
 *
 * The cache is an immutable [CallerIdIndex] snapshot swapped
 * atomically (build-then-swap); lookups on the PJSIP thread never
 * see a half-refilled cache, and ambiguous suffix keys resolve to
 * nobody instead of the first-indexed contact.
 *
 * Background-start fix (R-07): the cache used to be filled only by
 * the ViewModel collector, so a process revived by boot/watchdog/
 * alarm without the app being opened had an empty cache — saved
 * callers showed as bare numbers and the DND favourite exception
 * silently failed. Now RingivaDatabase.getInstance warms the cache
 * from the DB on IO at first DB creation, and [resolveWithFallback]
 * (for the incoming-call path) refreshes from the DB on a cache
 * miss and then falls back to the device PhoneLookup.
 */
class CallerIdResolver private constructor(private val appContext: Context?) {

    private data class Snapshot(
        val index: CallerIdIndex,
        // Keyed by Entry identity, not contact id: id-keying silently
        // returned the wrong contact whenever two cached entities
        // shared an id (e.g. unsaved id=0 entities).
        val byEntry: java.util.IdentityHashMap<CallerIdIndex.Entry, ContactEntity>,
        val loadedAtMs: Long
    )

    @Volatile
    private var snapshot: Snapshot =
        Snapshot(CallerIdIndex(emptyList()), java.util.IdentityHashMap(), 0L)

    companion object {
        private const val TAG = "CallerIdResolver"
        private const val REFRESH_THROTTLE_MS = 60_000L

        @Volatile
        private var INSTANCE: CallerIdResolver? = null

        fun getInstance(context: Context): CallerIdResolver {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: CallerIdResolver(context.applicationContext)
                    .also { INSTANCE = it }
            }
        }

        /**
         * Test-only: a resolver with no Android context. Only the
         * in-memory index lookups are valid on it. Production always
         * goes through getInstance(), so appContext is never null.
         */
        fun forTest(): CallerIdResolver = CallerIdResolver(null)
    }

    /** Replaces the cache with a freshly built index (atomic swap). */
    fun updateCache(contacts: List<ContactEntity>) {
        val entries = contacts.map { contact ->
            CallerIdIndex.Entry(
                id = contact.id,
                name = contact.name,
                primaryNumber = contact.primaryNumber,
                secondaryNumber = contact.secondaryNumber,
                sipUri = contact.sipUri,
                isFavorite = contact.isFavorite
            )
        }
        val byEntry = java.util.IdentityHashMap<CallerIdIndex.Entry, ContactEntity>()
        entries.forEachIndexed { i, entry -> byEntry[entry] = contacts[i] }
        snapshot = Snapshot(
            index = CallerIdIndex(entries),
            byEntry = byEntry,
            loadedAtMs = System.currentTimeMillis()
        )
        SipLogger.log(
            TAG,
            "Indexed ${contacts.size} contacts for instant Caller ID resolution",
            false
        )
    }

    fun isCacheLoaded(): Boolean = snapshot.loadedAtMs > 0L

    /**
     * Loads contacts from the Room DB into the cache. Suspend: call
     * from IO. This is the background-revival path (R-07) — it does
     * not need the UI or the ViewModel to exist.
     */
    suspend fun refreshFromDatabase(context: Context) {
        val contacts = RingivaDatabase.getInstance(context)
            .contactDao().getAllContactsList()
        updateCache(contacts)
    }

    private fun entityFor(entry: CallerIdIndex.Entry?): ContactEntity? =
        entry?.let { snapshot.byEntry[it] }

    /**
     * Instant in-memory resolution. Safe on any thread, including
     * the SIP worker thread. Cache-only: use [resolveWithFallback]
     * on the incoming-call path so a cold background process still
     * resolves.
     */
    fun resolve(rawInput: String?): ContactEntity? =
        entityFor(snapshot.index.resolve(rawInput))

    /**
     * Incoming-call resolution with honest fallbacks (R-07):
     * cache -> DB refresh (throttled, bounded) -> device PhoneLookup.
     * The DB refresh is what makes the DND favourite exception work
     * after background revival, because only the DB knows favourites.
     * Bounded by [timeoutMs] so the PJSIP thread never waits forever;
     * on timeout the call proceeds unresolved rather than hanging.
     */
    fun resolveWithFallback(
        rawInput: String?,
        timeoutMs: Long = 2_000L
    ): ContactEntity? {
        resolve(rawInput)?.let { return it }
        val ctx = appContext ?: return null
        val stale = System.currentTimeMillis() - snapshot.loadedAtMs >
            REFRESH_THROTTLE_MS
        if (!isCacheLoaded() || stale) {
            try {
                runBlocking {
                    withTimeoutOrNull(timeoutMs) { refreshFromDatabase(ctx) }
                }
            } catch (e: Throwable) {
                SipLogger.log(TAG, "Caller-ID DB refresh failed: ${e.message}", true)
            }
            resolve(rawInput)?.let { return it }
        }
        return queryDevicePhoneLookup(rawInput ?: "")
    }

    /**
     * DND favourite exception, shared-number safe: true when any
     * contact matching this caller is a Ringiva favourite. Uses the
     * same fallback refresh as [resolveWithFallback] so it works
     * after background revival.
     */
    fun isFavoriteCaller(rawInput: String?, timeoutMs: Long = 2_000L): Boolean {
        if (snapshot.index.anyFavoriteMatch(rawInput)) return true
        val ctx = appContext ?: return false
        val stale = System.currentTimeMillis() - snapshot.loadedAtMs >
            REFRESH_THROTTLE_MS
        if (!isCacheLoaded() || stale) {
            try {
                runBlocking {
                    withTimeoutOrNull(timeoutMs) { refreshFromDatabase(ctx) }
                }
            } catch (_: Throwable) {
            }
            if (snapshot.index.anyFavoriteMatch(rawInput)) return true
        }
        return false
    }

    /**
     * STRICT same-number match for the OUTGOING call target only
     * (v1.1.19): a typed partial dial must never resolve to a
     * contact. See CallerIdIndex.resolveExact.
     */
    fun resolveExact(rawInput: String?): ContactEntity? =
        entityFor(snapshot.index.resolveExact(rawInput))

    /**
     * The name that may be shown as the call target for
     * [numberOrUri] (v1.1.19): only the exact match's name.
     */
    fun validatedCallName(numberOrUri: String, claimedName: String): String {
        val exact = resolveExact(numberOrUri) ?: return ""
        if (claimedName.isNotBlank() && exact.name == claimedName) {
            return claimedName
        }
        return exact.name
    }

    /** Dialpad substring matching over the precomputed index. */
    fun findMatchesForDialpad(query: String, limit: Int = 3): List<ContactEntity> =
        snapshot.index.findMatchesForDialpad(query, limit)
            .mapNotNull { snapshot.byEntry[it] }

    /**
     * Fallback lookup in the Android Contacts Provider, used when
     * the DB cache has no match (e.g. a phone-book contact that has
     * not synced into Ringiva yet). Name only — a device contact is
     * never a Ringiva favourite, so isFavorite stays false.
     */
    fun queryDevicePhoneLookup(number: String): ContactEntity? {
        val clean = SipUriUtils.extractUserOrNumber(number)
        if (clean.isBlank()) return null
        val ctx = appContext ?: return null
        try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(clean)
            )
            val projection = arrayOf(
                ContactsContract.PhoneLookup._ID,
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.NUMBER,
                ContactsContract.PhoneLookup.LOOKUP_KEY
            )
            ctx.contentResolver.query(uri, projection, null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(
                            ContactsContract.PhoneLookup.DISPLAY_NAME
                        )
                        val numIdx = cursor.getColumnIndex(
                            ContactsContract.PhoneLookup.NUMBER
                        )
                        val idIdx = cursor.getColumnIndex(
                            ContactsContract.PhoneLookup._ID
                        )
                        val lookupIdx = cursor.getColumnIndex(
                            ContactsContract.PhoneLookup.LOOKUP_KEY
                        )
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                        val num = if (numIdx >= 0) cursor.getString(numIdx) else clean
                        val id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L
                        val lookup =
                            if (lookupIdx >= 0) cursor.getString(lookupIdx) else null
                        if (!name.isNullOrBlank()) {
                            return ContactEntity(
                                id = 0,
                                name = name,
                                primaryNumber = num ?: clean,
                                isDeviceContact = true,
                                deviceContactId = id,
                                deviceLookupKey = lookup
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
