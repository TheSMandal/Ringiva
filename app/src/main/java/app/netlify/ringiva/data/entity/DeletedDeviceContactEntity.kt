package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Tombstone for a device contact the user deleted inside Ringiva
 * (v1.1.25, audit R-08). Without it, the next device-contacts sync
 * re-inserted the deleted contact from the phone book. Keys are
 * "lookup:<deviceLookupKey>" and "num:<canonical number>" (see
 * ContactsReconcile). Saving a contact with that lookup/number
 * again clears the tombstone. Added in DB v2 (migration 1->2).
 */
@Entity(tableName = "deleted_device_contacts")
data class DeletedDeviceContactEntity(
    @PrimaryKey
    val tombstoneKey: String,
    val deletedAt: Long = System.currentTimeMillis()
)
