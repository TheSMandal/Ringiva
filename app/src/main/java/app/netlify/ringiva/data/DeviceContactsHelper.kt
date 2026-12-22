package app.netlify.ringiva.data

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.sip.SipLogger

/**
 * Android Device Contacts Provider bridge (v1.1.25, audit M-23).
 *
 * Scoped model: contacts are grouped by CONTACT_ID, so a person
 * with two numbers is ONE card with primary + secondary (the old
 * dedupe-by-number split them and hid a second person sharing a
 * number), blank names show the number instead of a fake "Contact",
 * and short numbers are kept. Update touches only the phone row
 * that holds the old primary number (and the name row of the same
 * raw contact) — never every phone row of the aggregated contact.
 * Delete removes only the raw contact(s) belonging to the stored
 * account / holding the stored number — never the whole aggregated
 * contact across Google+SIM accounts. Insert returns the new
 * contact id + lookup key so the DB row is linked from the start.
 * Visible card shape is unchanged.
 */
object DeviceContactsHelper {
    private const val TAG = "DeviceContactsHelper"

    fun hasReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

    // Backward-compatibility alias
    fun hasContactsPermission(context: Context): Boolean = hasReadPermission(context)

    private data class PhoneRow(
        val number: String,
        val type: Int,
        val isSuperPrimary: Boolean,
        val rawContactId: Long
    )

    /**
     * Reads all device contacts grouped by contact id.
     * Returns null when the read could not be performed (no
     * permission / provider error) so callers never mistake a
     * failed read for an empty phone book and delete synced rows.
     */
    fun loadDeviceContactsOrNull(context: Context): List<ContactEntity>? {
        if (!hasReadPermission(context)) {
            SipLogger.log(TAG, "Cannot load contacts: READ_CONTACTS permission not granted", false)
            return null
        }

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID
        )

        return try {
            // contactId -> (lookupKey, name, phone rows)
            val grouped = linkedMapOf<Long, Triple<String?, String?, MutableList<PhoneRow>>>()
            val accountCache = mutableMapOf<Long, Pair<String?, String?>>()

            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
            )?.use { c ->
                val idIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val lookupIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
                val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numberIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val superIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY)
                val rawIdIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID)

                while (c.moveToNext()) {
                    val contactId = if (idIdx >= 0) c.getLong(idIdx) else 0L
                    val lookupKey = if (lookupIdx >= 0) c.getString(lookupIdx) else null
                    val rawName = if (nameIdx >= 0) c.getString(nameIdx) else null
                    val rawNumber = if (numberIdx >= 0) c.getString(numberIdx) else null
                    val type = if (typeIdx >= 0) c.getInt(typeIdx) else 0
                    val isSuper = superIdx >= 0 && c.getInt(superIdx) != 0
                    val rawContactId = if (rawIdIdx >= 0) c.getLong(rawIdIdx) else 0L

                    val number = rawNumber?.trim().orEmpty()
                    // Keep short codes too; drop only truly empty rows.
                    if (number.isBlank() ||
                        number.none { it.isDigit() || it == '*' || it == '#' }
                    ) {
                        continue
                    }
                    val entry = grouped.getOrPut(contactId) {
                        Triple(lookupKey, rawName?.trim(), mutableListOf())
                    }
                    entry.third.add(PhoneRow(number, type, isSuper, rawContactId))
                }
            }

            val contactsList = grouped.mapNotNull { (contactId, triple) ->
                val (lookupKey, rawName, rows) = triple
                if (rows.isEmpty()) return@mapNotNull null
                // Primary: super-primary, else mobile, else first.
                // Secondary: next distinct canonical number. Further
                // numbers exist in the phone book but the card model
                // holds two; they are not destroyed, just not shown.
                val ordered = rows.sortedWith(
                    compareByDescending<PhoneRow> { it.isSuperPrimary }
                        .thenByDescending {
                            it.type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        }
                )
                val primary = ordered.first()
                val primaryKey = PhoneCanonical.canonicalKey(primary.number)
                val secondary = ordered.drop(1).firstOrNull { row ->
                    PhoneCanonical.canonicalKey(row.number) != primaryKey
                }
                // Honest name: the number itself, never fake "Contact".
                val name = rawName?.takeIf { it.isNotBlank() }
                    ?: SipUriUtils.formatDisplayNumber(primary.number)
                val (accType, accName) = if (primary.rawContactId > 0) {
                    accountCache.getOrPut(primary.rawContactId) {
                        queryRawContactAccount(context, primary.rawContactId)
                    }
                } else {
                    Pair(null, null)
                }
                ContactEntity(
                    id = 0,
                    name = name,
                    primaryNumber = primary.number,
                    secondaryNumber = secondary?.number,
                    // NEVER from the phone's STARRED flag: Ringiva
                    // favourites are only what the user stars inside
                    // Ringiva (v1.1.9 rule, unchanged).
                    isFavorite = false,
                    avatarColorHex = SafeColor.avatarColorFor(name),
                    isDeviceContact = true,
                    deviceContactId = contactId,
                    deviceLookupKey = lookupKey,
                    accountType = accType,
                    accountName = accName
                )
            }
            SipLogger.log(TAG, "Loaded ${contactsList.size} contacts from device address book")
            contactsList
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Error loading device contacts: ${e.message}", true)
            null
        }
    }

    /** Legacy shape: empty list on failure. Prefer
     *  [loadDeviceContactsOrNull] wherever deletions could follow. */
    fun loadDeviceContacts(context: Context): List<ContactEntity> =
        loadDeviceContactsOrNull(context) ?: emptyList()

    private fun queryRawContactAccount(
        context: Context,
        rawContactId: Long
    ): Pair<String?, String?> {
        try {
            val uri = ContentUris.withAppendedId(
                ContactsContract.RawContacts.CONTENT_URI, rawContactId
            )
            val proj = arrayOf(
                ContactsContract.RawContacts.ACCOUNT_TYPE,
                ContactsContract.RawContacts.ACCOUNT_NAME
            )
            context.contentResolver.query(uri, proj, null, null, null)?.use { cur ->
                if (cur.moveToFirst()) {
                    val typeIdx = cur.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                    val nameIdx = cur.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
                    val type = if (typeIdx >= 0) cur.getString(typeIdx) else null
                    val name = if (nameIdx >= 0) cur.getString(nameIdx) else null
                    return Pair(type, name)
                }
            }
        } catch (_: Throwable) {
        }
        return Pair(null, null)
    }

    private data class RawContactInfo(
        val rawId: Long,
        val accountType: String?,
        val accountName: String?
    )

    private fun rawContactsOf(context: Context, contactId: Long): List<RawContactInfo> {
        val out = mutableListOf<RawContactInfo>()
        try {
            context.contentResolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                arrayOf(
                    ContactsContract.RawContacts._ID,
                    ContactsContract.RawContacts.ACCOUNT_TYPE,
                    ContactsContract.RawContacts.ACCOUNT_NAME
                ),
                "${ContactsContract.RawContacts.CONTACT_ID} = ?",
                arrayOf(contactId.toString()),
                null
            )?.use { cur ->
                val idIdx = cur.getColumnIndex(ContactsContract.RawContacts._ID)
                val typeIdx = cur.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                val nameIdx = cur.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
                while (cur.moveToNext()) {
                    out.add(
                        RawContactInfo(
                            rawId = if (idIdx >= 0) cur.getLong(idIdx) else 0L,
                            accountType = if (typeIdx >= 0) cur.getString(typeIdx) else null,
                            accountName = if (nameIdx >= 0) cur.getString(nameIdx) else null
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** Raw contact ids that hold a phone row matching [numbers]. */
    private fun rawIdsHoldingNumbers(
        context: Context,
        contactId: Long,
        numbers: List<String>
    ): Set<Long> {
        val wanted = numbers.map { PhoneCanonical.canonicalKey(it) }
            .filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return emptySet()
        val out = mutableSetOf<Long>()
        try {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(
                    ContactsContract.Data.RAW_CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.Data.CONTACT_ID} = ? AND " +
                    "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(
                    contactId.toString(),
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                ),
                null
            )?.use { cur ->
                val rawIdx = cur.getColumnIndex(ContactsContract.Data.RAW_CONTACT_ID)
                val numIdx = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cur.moveToNext()) {
                    val num = if (numIdx >= 0) cur.getString(numIdx) else null
                    if (num != null &&
                        PhoneCanonical.canonicalKey(num) in wanted &&
                        rawIdx >= 0
                    ) {
                        out.add(cur.getLong(rawIdx))
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /**
     * Deletes this contact from the device address book, scoped to
     * the raw contact(s) of the stored account (or holding the
     * stored number when no account is stored). Other raw accounts
     * aggregated into the same person (Google + SIM) are untouched.
     * Returns false honestly when nothing was deleted.
     */
    fun deleteDeviceContact(context: Context, contact: ContactEntity): Boolean {
        if (!hasWritePermission(context)) {
            SipLogger.log(TAG, "Cannot delete device contact: WRITE_CONTACTS permission not granted", true)
            return false
        }
        val contactId = contact.deviceContactId?.takeIf { it > 0 }
            ?: return false
        return try {
            val raws = rawContactsOf(context, contactId)
            if (raws.isEmpty()) return false
            val numbers = listOfNotNull(
                contact.primaryNumber,
                contact.secondaryNumber
            )
            val holding = rawIdsHoldingNumbers(context, contactId, numbers)
            val targets = when {
                // Stored account known: only that account's raw rows
                // that hold our number (or all of that account's rows
                // for this person when number matching finds none).
                contact.accountType != null || contact.accountName != null -> {
                    val sameAccount = raws.filter {
                        it.accountType == contact.accountType &&
                            it.accountName == contact.accountName
                    }
                    val scoped = sameAccount.filter { it.rawId in holding }
                    scoped.ifEmpty { sameAccount }
                }
                holding.isNotEmpty() -> raws.filter { it.rawId in holding }
                raws.size == 1 -> raws
                else -> emptyList() // ambiguous: delete nothing, report false
            }
            if (targets.isEmpty()) {
                SipLogger.log(TAG, "Delete device contact: no scoped raw contact found", true)
                return false
            }
            var deletedRows = 0
            for (target in targets) {
                val uri = ContentUris.withAppendedId(
                    ContactsContract.RawContacts.CONTENT_URI, target.rawId
                )
                deletedRows += context.contentResolver.delete(uri, null, null)
            }
            SipLogger.log(TAG, "Deleted device contact (rows affected: $deletedRows)")
            deletedRows > 0
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to delete device contact: ${e.message}", true)
            false
        }
    }

    /**
     * Updates name + primary number in the device address book,
     * scoped to the single phone row holding the old primary number
     * and the name row of that same raw contact. Other numbers of
     * the person are never rewritten. Returns false when the row
     * cannot be found or nothing changed.
     */
    fun updateDeviceContact(
        context: Context,
        contact: ContactEntity,
        newName: String,
        newNumber: String
    ): Boolean {
        if (!hasWritePermission(context)) return false
        val contactId = contact.deviceContactId?.takeIf { it > 0 }
            ?: return false
        return try {
            // Find the exact phone Data row holding the old number.
            var phoneRowId = -1L
            var phoneRawId = -1L
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(
                    ContactsContract.Data._ID,
                    ContactsContract.Data.RAW_CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.Data.CONTACT_ID} = ? AND " +
                    "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(
                    contactId.toString(),
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                ),
                null
            )?.use { cur ->
                val idIdx = cur.getColumnIndex(ContactsContract.Data._ID)
                val rawIdx = cur.getColumnIndex(ContactsContract.Data.RAW_CONTACT_ID)
                val numIdx = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val wantedKey = PhoneCanonical.canonicalKey(contact.primaryNumber)
                while (cur.moveToNext()) {
                    val num = if (numIdx >= 0) cur.getString(numIdx) else null
                    if (num != null &&
                        PhoneCanonical.canonicalKey(num) == wantedKey
                    ) {
                        phoneRowId = if (idIdx >= 0) cur.getLong(idIdx) else -1L
                        phoneRawId = if (rawIdx >= 0) cur.getLong(rawIdx) else -1L
                        break
                    }
                }
            }
            if (phoneRowId <= 0L) {
                SipLogger.log(TAG, "Update device contact: phone row not found", true)
                return false
            }

            val ops = arrayListOf<ContentProviderOperation>()
            ops.add(
                ContentProviderOperation.newUpdate(
                    ContentUris.withAppendedId(
                        ContactsContract.Data.CONTENT_URI, phoneRowId
                    )
                )
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.NUMBER, newNumber
                    )
                    .build()
            )
            if (phoneRawId > 0L) {
                ops.add(
                    ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                        .withSelection(
                            "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                                "${ContactsContract.Data.MIMETYPE} = ?",
                            arrayOf(
                                phoneRawId.toString(),
                                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                            )
                        )
                        .withValue(
                            ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                            newName
                        )
                        .build()
                )
            }
            val results = context.contentResolver.applyBatch(
                ContactsContract.AUTHORITY, ops
            )
            val changed = results.any { (it.count ?: 0) > 0 }
            SipLogger.log(TAG, "Updated device contact (changed: $changed)")
            changed
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to update device contact: ${e.message}", true)
            false
        }
    }

    data class InsertedDeviceContact(
        val deviceContactId: Long?,
        val deviceLookupKey: String?,
        val accountType: String?,
        val accountName: String?
    )

    /**
     * Adds a contact to the device address book and returns its
     * identity (contact id + lookup key) so the Ringiva DB row is
     * linked immediately instead of being matched by number later.
     * Null on failure (including missing WRITE_CONTACTS).
     */
    fun insertDeviceContactReturning(
        context: Context,
        name: String,
        number: String,
        sipUri: String? = null
    ): InsertedDeviceContact? {
        if (!hasWritePermission(context)) return null
        return try {
            val ops = arrayListOf<ContentProviderOperation>()
            val rawContactInsertIndex = ops.size
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(
                        ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex
                    )
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name
                    )
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(
                        ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex
                    )
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
            if (!sipUri.isNullOrBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(
                            ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex
                        )
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.SipAddress.CONTENT_ITEM_TYPE
                        )
                        .withValue(
                            ContactsContract.CommonDataKinds.SipAddress.SIP_ADDRESS, sipUri
                        )
                        .build()
                )
            }
            val results = context.contentResolver.applyBatch(
                ContactsContract.AUTHORITY, ops
            )
            val rawUri = results.firstOrNull()?.uri
            val rawId = rawUri?.let { ContentUris.parseId(it) } ?: -1L
            if (rawId <= 0L) {
                // Insert reported success but gave no identity:
                // honest partial result, sync will link by number.
                return InsertedDeviceContact(null, null, null, null)
            }
            var contactId: Long? = null
            var lookupKey: String? = null
            var accountType: String? = null
            var accountName: String? = null
            context.contentResolver.query(
                ContentUris.withAppendedId(
                    ContactsContract.RawContacts.CONTENT_URI, rawId
                ),
                arrayOf(
                    ContactsContract.RawContacts.CONTACT_ID,
                    ContactsContract.RawContacts.ACCOUNT_TYPE,
                    ContactsContract.RawContacts.ACCOUNT_NAME
                ),
                null, null, null
            )?.use { cur ->
                if (cur.moveToFirst()) {
                    val cidIdx = cur.getColumnIndex(ContactsContract.RawContacts.CONTACT_ID)
                    val typeIdx = cur.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                    val nameIdx = cur.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
                    contactId = if (cidIdx >= 0) cur.getLong(cidIdx) else null
                    accountType = if (typeIdx >= 0) cur.getString(typeIdx) else null
                    accountName = if (nameIdx >= 0) cur.getString(nameIdx) else null
                }
            }
            contactId?.let { cid ->
                context.contentResolver.query(
                    ContentUris.withAppendedId(
                        ContactsContract.Contacts.CONTENT_URI, cid
                    ),
                    arrayOf(ContactsContract.Contacts.LOOKUP_KEY),
                    null, null, null
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        val idx = cur.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY)
                        lookupKey = if (idx >= 0) cur.getString(idx) else null
                    }
                }
            }
            SipLogger.log(TAG, "Inserted new device contact '$name'")
            InsertedDeviceContact(contactId, lookupKey, accountType, accountName)
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to insert device contact: ${e.message}", true)
            null
        }
    }

    /** Legacy Boolean shape. */
    fun insertDeviceContact(
        context: Context,
        name: String,
        number: String,
        sipUri: String? = null
    ): Boolean = insertDeviceContactReturning(context, name, number, sipUri) != null

    /** Human-readable source label for a contact. */
    fun getAccountDescription(contact: ContactEntity): String {
        if (!contact.isDeviceContact) return "Ringiva Contact"
        val type = contact.accountType?.lowercase() ?: ""
        val name = contact.accountName ?: ""
        return when {
            type.contains("google") ->
                if (name.isNotBlank()) "Google Account ($name)" else "Google Account"
            type.contains("sim") -> "SIM Card"
            type.contains("whatsapp") -> "WhatsApp"
            type.contains("telegram") -> "Telegram"
            name.isNotBlank() -> "$name ($type)"
            else -> "Device Phone Storage"
        }
    }

    fun isSynchronizedAccount(contact: ContactEntity): Boolean {
        if (!contact.isDeviceContact) return false
        val type = contact.accountType?.lowercase() ?: ""
        return type.contains("google") || type.contains("exchange") ||
            type.contains("cloud") || type.contains("sync")
    }
}
