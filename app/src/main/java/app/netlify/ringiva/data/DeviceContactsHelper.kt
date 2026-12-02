package app.netlify.ringiva.data

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.sip.SipLogger

/**
 * Android Device Contacts Provider bridge for Ringiva.
 * Handles reading, writing, updating, deleting, and identifying account origins
 * (e.g. Google Accounts, SIM cards, device storage) with proper ContentResolver operations.
 */
object DeviceContactsHelper {
    private const val TAG = "DeviceContactsHelper"

    fun hasReadPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasWritePermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    // Backward-compatibility alias
    fun hasContactsPermission(context: Context): Boolean = hasReadPermission(context)

    /**
     * Reads all device contacts with their raw IDs, lookup keys, and account metadata.
     */
    fun loadDeviceContacts(context: Context): List<ContactEntity> {
        if (!hasReadPermission(context)) {
            SipLogger.log(TAG, "Cannot load contacts: READ_CONTACTS permission not granted", false)
            return emptyList()
        }

        val contactsList = mutableListOf<ContactEntity>()
        val seenKeys = mutableSetOf<String>()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID
        )

        try {
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
            )

            // Cache of RawContactID -> (AccountType, AccountName)
            val accountCache = mutableMapOf<Long, Pair<String?, String?>>()

            cursor?.use { c ->
                val idIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val lookupIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
                val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numberIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val rawIdIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID)

                while (c.moveToNext()) {
                    val contactId = if (idIdx >= 0) c.getLong(idIdx) else 0L
                    val lookupKey = if (lookupIdx >= 0) c.getString(lookupIdx) else null
                    val rawName = if (nameIdx >= 0) c.getString(nameIdx) else null
                    val rawNumber = if (numberIdx >= 0) c.getString(numberIdx) else null
                    val rawContactId = if (rawIdIdx >= 0) c.getLong(rawIdIdx) else 0L

                    val name = rawName?.trim()?.ifBlank { "Contact" } ?: "Contact"
                    val number = rawNumber?.trim() ?: ""

                    // Dedupe by NORMALIZED number (digits + leading +):
                    // the same person stored as "+91 76992 53606" and
                    // "+917699253606" is ONE contact, not two cards.
                    // The old key "$name|$number" kept both formats.
                    val dedupeKey = SipUriUtils.normalizePhoneNumber(number)
                    if (number.length >= 3 && dedupeKey.isNotBlank() && seenKeys.add(dedupeKey)) {
                        val (accType, accName) = if (rawContactId > 0) {
                            accountCache.getOrPut(rawContactId) {
                                queryRawContactAccount(context, rawContactId)
                            }
                        } else Pair(null, null)

                        val avatarColor = getAvatarColor(name)
                        contactsList.add(
                            ContactEntity(
                                id = 0,
                                name = name,
                                primaryNumber = number,
                                // NEVER from the phone's STARRED flag:
                                // a contact starred in the phone's own
                                // Contacts app is NOT a Ringiva
                                // favourite. App favourites are ONLY
                                // what the user stars inside Ringiva —
                                // otherwise every fresh sync re-adds
                                // auto-favourites, even after uninstall.
                                isFavorite = false,
                                avatarColorHex = avatarColor,
                                isDeviceContact = true,
                                deviceContactId = contactId,
                                deviceLookupKey = lookupKey,
                                accountType = accType,
                                accountName = accName
                            )
                        )
                    }
                }
            }
            SipLogger.log(TAG, "Loaded ${contactsList.size} contacts from device address book")
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Error loading device contacts: ${e.message}", true)
        }

        return contactsList
    }

    private fun queryRawContactAccount(context: Context, rawContactId: Long): Pair<String?, String?> {
        try {
            val uri = ContentUris.withAppendedId(ContactsContract.RawContacts.CONTENT_URI, rawContactId)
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
        } catch (_: Throwable) {}
        return Pair(null, null)
    }

    /**
     * Deletes a contact from the Android device Contacts Provider.
     * Accurately targets the contact by lookup key or URI.
     */
    fun deleteDeviceContact(context: Context, contact: ContactEntity): Boolean {
        if (!hasWritePermission(context)) {
            SipLogger.log(TAG, "Cannot delete device contact: WRITE_CONTACTS permission not granted", true)
            return false
        }

        try {
            var deletedRows = 0
            val resolver = context.contentResolver

            // 1. Prefer lookup URI if available
            if (!contact.deviceLookupKey.isNullOrBlank() && contact.deviceContactId != null && contact.deviceContactId > 0) {
                val lookupUri = ContactsContract.Contacts.getLookupUri(contact.deviceContactId, contact.deviceLookupKey)
                if (lookupUri != null) {
                    deletedRows = resolver.delete(lookupUri, null, null)
                }
            }

            // 2. Fallback to ContentUris with deviceContactId
            if (deletedRows <= 0 && contact.deviceContactId != null && contact.deviceContactId > 0) {
                val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contact.deviceContactId)
                deletedRows = resolver.delete(contactUri, null, null)
            }

            // 3. Fallback matching phone number and name specifically
            if (deletedRows <= 0) {
                val where = "${ContactsContract.CommonDataKinds.Phone.NUMBER} = ? AND ${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} = ?"
                val rawWhere = "${ContactsContract.RawContacts.CONTACT_ID} IN (SELECT ${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} FROM data WHERE $where)"
                deletedRows = resolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    rawWhere,
                    arrayOf(contact.primaryNumber, contact.name)
                )
            }

            SipLogger.log(TAG, "Deleted device contact '${contact.name}' (rows affected: $deletedRows)")
            return deletedRows > 0
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to delete device contact: ${e.message}", true)
            return false
        }
    }

    /**
     * Updates an existing contact in the Android device address book.
     */
    fun updateDeviceContact(
        context: Context,
        contact: ContactEntity,
        newName: String,
        newNumber: String
    ): Boolean {
        if (!hasWritePermission(context)) return false

        try {
            val contactId = contact.deviceContactId ?: return false
            val ops = arrayListOf<ContentProviderOperation>()

            // Update Name
            val nameWhere = "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection(nameWhere, arrayOf(contactId.toString(), ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE))
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, newName)
                    .build()
            )

            // Update Phone
            val phoneWhere = "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection(phoneWhere, arrayOf(contactId.toString(), ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE))
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, newNumber)
                    .build()
            )

            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            SipLogger.log(TAG, "Successfully updated device contact '$newName'")
            return true
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to update device contact: ${e.message}", true)
            return false
        }
    }

    /**
     * Adds a new contact directly to Android's device address book.
     */
    fun insertDeviceContact(
        context: Context,
        name: String,
        number: String,
        sipUri: String? = null
    ): Boolean {
        if (!hasWritePermission(context)) return false

        try {
            val ops = arrayListOf<ContentProviderOperation>()
            val rawContactInsertIndex = ops.size

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )

            // Name
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                    .build()
            )

            // Number
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                    .build()
            )

            // SIP Address if provided
            if (!sipUri.isNullOrBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.SipAddress.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.SipAddress.SIP_ADDRESS, sipUri)
                        .build()
                )
            }

            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            SipLogger.log(TAG, "Inserted new device contact '$name'")
            return true
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to insert device contact: ${e.message}", true)
            return false
        }
    }

    /**
     * Determines human-readable source label for a contact.
     */
    fun getAccountDescription(contact: ContactEntity): String {
        if (!contact.isDeviceContact) {
            return "Ringiva Contact"
        }
        val type = contact.accountType?.lowercase() ?: ""
        val name = contact.accountName ?: ""

        return when {
            type.contains("google") -> {
                if (name.isNotBlank()) "Google Account ($name)" else "Google Account"
            }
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
        return type.contains("google") || type.contains("exchange") || type.contains("cloud") || type.contains("sync")
    }

    private fun getAvatarColor(name: String): String {
        val colors = listOf(
            "#5CB82A", "#3B82F6", "#8B5CF6", "#EC4899",
            "#F59E0B", "#10B981", "#06B6D4", "#6366F1"
        )
        val hash = kotlin.math.abs(name.hashCode())
        return colors[hash % colors.size]
    }
}
