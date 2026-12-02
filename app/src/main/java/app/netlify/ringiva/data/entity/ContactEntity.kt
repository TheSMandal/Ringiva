package app.netlify.ringiva.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "contacts")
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
