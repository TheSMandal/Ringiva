package app.netlify.ringiva.data

import app.netlify.ringiva.data.entity.ContactEntity

/**
 * Device-contacts reconcile (v1.1.25, audit R-08). Pure planning
 * logic over entities — the ViewModel applies the plan inside one
 * Room transaction under a mutex. No Android imports.
 *
 * The old sync only inserted absent numbers, so phone-book renames,
 * renumbers and deletions never propagated, a contact deleted in
 * Ringiva was re-inserted by the next sync, and format variants
 * (+91 / 91 / 0 / secondary) duplicated. Reconcile keying, in order:
 * device lookup key, then device contact id, then canonical number
 * (primary or secondary, [PhoneCanonical]).
 *
 * Safety rules (a wrong key must never destroy user data):
 *  - Ringiva-only contacts (isDeviceContact = false) are never
 *    deleted by sync. A device contact matching one by canonical
 *    number LINKS it (device ids adopted, every user field kept);
 *    from then on phone-book name/number changes propagate.
 *  - Favourites and Ringiva-local fields (blocked flag, custom
 *    ringtone/vibration, preferred account, SIP URI, avatar colour)
 *    survive every update; duplicate rows merge favourite = OR.
 *  - Device rows missing from the phone book are deleted ONLY when
 *    the device read genuinely succeeded ([deviceReadOk]) and the
 *    phone book was not empty — an empty read is treated as a
 *    provider/permission glitch, never as "user deleted everyone".
 *  - Tombstoned device contacts (deleted inside Ringiva) are never
 *    re-inserted; a leftover DB row for one is removed.
 */
object ContactsReconcile {

    data class Plan(
        val toInsert: List<ContactEntity>,
        val toUpdate: List<ContactEntity>,
        val toDeleteIds: List<Long>,
        val skippedTombstoned: Int
    )

    fun tombstoneKeyForLookup(lookupKey: String): String = "lookup:$lookupKey"
    fun tombstoneKeyForNumber(rawNumber: String): String =
        "num:${PhoneCanonical.canonicalKey(rawNumber)}"

    /** All tombstone keys that must suppress [contact] reappearing. */
    fun tombstoneKeysFor(contact: ContactEntity): Set<String> {
        val keys = mutableSetOf<String>()
        contact.deviceLookupKey?.takeIf { it.isNotBlank() }
            ?.let { keys.add(tombstoneKeyForLookup(it)) }
        PhoneCanonical.canonicalKey(contact.primaryNumber)
            .takeIf { it.isNotEmpty() }
            ?.let { keys.add("num:$it") }
        contact.secondaryNumber?.let { secondary ->
            PhoneCanonical.canonicalKey(secondary)
                .takeIf { it.isNotEmpty() }
                ?.let { keys.add("num:$it") }
        }
        return keys
    }

    private fun canonicalNumbers(contact: ContactEntity): Set<String> {
        val out = mutableSetOf<String>()
        PhoneCanonical.canonicalKey(contact.primaryNumber)
            .takeIf { it.isNotEmpty() }?.let { out.add(it) }
        contact.secondaryNumber?.let { secondary ->
            PhoneCanonical.canonicalKey(secondary)
                .takeIf { it.isNotEmpty() }?.let { out.add(it) }
        }
        return out
    }

    fun reconcile(
        existing: List<ContactEntity>,
        device: List<ContactEntity>,
        tombstoneKeys: Set<String>,
        deviceReadOk: Boolean
    ): Plan {
        val toInsert = mutableListOf<ContactEntity>()
        val toUpdate = mutableListOf<ContactEntity>()
        val toDeleteIds = mutableListOf<Long>()
        var skippedTombstoned = 0

        val consumedIds = mutableSetOf<Long>()
        val byLookup = existing
            .filter { !it.deviceLookupKey.isNullOrBlank() }
            .groupBy { it.deviceLookupKey!! }
        val byDeviceId = existing
            .filter { it.isDeviceContact && (it.deviceContactId ?: 0L) > 0L }
            .groupBy { it.deviceContactId!! }
        val byCanonical = mutableMapOf<String, MutableList<ContactEntity>>()
        for (contact in existing) {
            for (key in canonicalNumbers(contact)) {
                byCanonical.getOrPut(key) { mutableListOf() }.add(contact)
            }
        }

        fun unconsumed(candidates: List<ContactEntity>?): List<ContactEntity> =
            candidates.orEmpty().filter { it.id !in consumedIds }

        // Device list may itself contain duplicates (same lookup or
        // same canonical number from two raw accounts the provider
        // did not aggregate): first wins, the rest are ignored.
        val seenDeviceLookups = mutableSetOf<String>()
        val seenDeviceCanonicals = mutableSetOf<String>()

        for (deviceContact in device) {
            val lookup = deviceContact.deviceLookupKey?.takeIf { it.isNotBlank() }
            if (lookup != null && !seenDeviceLookups.add(lookup)) continue
            val deviceCanonicals = canonicalNumbers(deviceContact)
            // Shared-number second person: different lookup, same
            // number — that is a real second card, not a duplicate.
            // Only suppress when there is no lookup to tell them apart.
            if (lookup == null && deviceCanonicals.any { it in seenDeviceCanonicals }) {
                continue
            }
            seenDeviceCanonicals.addAll(deviceCanonicals)

            val tombstoned = tombstoneKeysFor(deviceContact)
                .any { it in tombstoneKeys }
            if (tombstoned) {
                skippedTombstoned++
                // A leftover row for a tombstoned contact goes away;
                // the phone-book copy itself is left untouched.
                val leftovers = unconsumed(lookup?.let { byLookup[it] }) +
                    deviceCanonicals.flatMap { unconsumed(byCanonical[it]) }
                for (leftover in leftovers.distinctBy { it.id }) {
                    if (leftover.isDeviceContact) {
                        consumedIds.add(leftover.id)
                        toDeleteIds.add(leftover.id)
                    }
                }
                continue
            }

            // Device-id / canonical matches are only trusted when
            // the stored row has no lookup key of its own or it is
            // the same one: two people sharing a number (different
            // lookup keys) must never steal each other's row, and a
            // stale device id must not override the lookup key.
            fun lookupCompatible(candidate: ContactEntity): Boolean {
                val storedLookup = candidate.deviceLookupKey
                    ?.takeIf { it.isNotBlank() }
                return storedLookup == null || storedLookup == lookup
            }
            val candidates = (
                unconsumed(lookup?.let { byLookup[it] }) +
                    unconsumed(deviceContact.deviceContactId?.let { byDeviceId[it] })
                        .filter { lookupCompatible(it) } +
                    deviceCanonicals.flatMap { unconsumed(byCanonical[it]) }
                        .filter { lookupCompatible(it) }
                ).distinctBy { it.id }

            if (candidates.isEmpty()) {
                toInsert.add(
                    deviceContact.copy(
                        id = 0L,
                        isFavorite = false,
                        isDeviceContact = true
                    )
                )
                continue
            }

            // Keep the favourite row if any, else the oldest row;
            // merge favourite across duplicates, delete the rest.
            val keeper = candidates.sortedWith(
                compareByDescending<ContactEntity> { it.isFavorite }
                    .thenBy { it.id }
            ).first()
            val mergedFavorite = candidates.any { it.isFavorite }
            for (candidate in candidates) {
                consumedIds.add(candidate.id)
                if (candidate.id != keeper.id) toDeleteIds.add(candidate.id)
            }

            val updated = keeper.copy(
                name = deviceContact.name,
                primaryNumber = deviceContact.primaryNumber,
                secondaryNumber = deviceContact.secondaryNumber,
                sipUri = keeper.sipUri ?: deviceContact.sipUri,
                isFavorite = mergedFavorite,
                avatarColorHex = if (SafeColor.isValidHex(keeper.avatarColorHex)) {
                    keeper.avatarColorHex
                } else {
                    deviceContact.avatarColorHex
                },
                isDeviceContact = true,
                deviceContactId = deviceContact.deviceContactId
                    ?: keeper.deviceContactId,
                deviceLookupKey = deviceContact.deviceLookupKey
                    ?: keeper.deviceLookupKey,
                accountType = deviceContact.accountType ?: keeper.accountType,
                accountName = deviceContact.accountName ?: keeper.accountName
            )
            if (updated != keeper) toUpdate.add(updated)
        }

        // Phone-book deletions propagate — only on a trustworthy read.
        if (deviceReadOk && device.isNotEmpty()) {
            for (contact in existing) {
                if (contact.id in consumedIds) continue
                if (contact.isDeviceContact) {
                    toDeleteIds.add(contact.id)
                }
                // Ringiva-only contacts are never sync-deleted.
            }
        }

        return Plan(
            toInsert = toInsert,
            toUpdate = toUpdate,
            toDeleteIds = toDeleteIds.distinct(),
            skippedTombstoned = skippedTombstoned
        )
    }
}
