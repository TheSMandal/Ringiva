package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "blocked_numbers")
data class BlockedNumberEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val pattern: String,
    val blockType: String, // Number, SipUri, Prefix, Anonymous
    val label: String = "Blocked Caller",
    val createdAt: Long = System.currentTimeMillis()
)
