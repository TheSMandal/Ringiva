package app.netlify.ringiva.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// v1.1.25 (audit R-08/R-09): one DB row per device contact, enforced
// by the unique deviceLookupKey index (SQLite allows many NULLs, so
// Ringiva-only contacts are unaffected). The v1->v2 migration
// de-duplicates existing rows before creating the index.
@Entity(
    tableName = "contacts",
    indices = [
        Index(value = ["deviceLookupKey"], unique = true),
        Index(value = ["primaryNumber"])
    ]
)
data class ContactEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val primaryNumber: String,
    val secondaryNumber: String? = null,
    val sipUri: String? = null,
    val isFavorite: Boolean = false,
    val isBlocked: Boolean = false,
    val customRingtoneUri: String? = null,
    val customVibrationPattern: String? = "Default",
    val preferredAccountId: Long? = null,
    val avatarColorHex: String = "#5CB82A",
    @ColumnInfo(defaultValue = "0")
    val isDeviceContact: Boolean = false,
    @ColumnInfo(defaultValue = "NULL")
    val deviceContactId: Long? = null,
    @ColumnInfo(defaultValue = "NULL")
    val deviceLookupKey: String? = null,
    @ColumnInfo(defaultValue = "NULL")
    val accountType: String? = null,
    @ColumnInfo(defaultValue = "NULL")
    val accountName: String? = null
)
