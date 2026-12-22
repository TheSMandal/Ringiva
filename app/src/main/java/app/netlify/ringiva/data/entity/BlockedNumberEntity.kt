package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// v1.1.25 (audit M-05): exact duplicate rules are impossible at the
// DB level; canonical duplicates (+91… vs bare …) are de-duplicated
// in the ViewModel via BlockedMatcher.dedupeKey before insert.
@Entity(
    tableName = "blocked_numbers",
    indices = [
        Index(value = ["pattern", "blockType"], unique = true)
    ]
)
data class BlockedNumberEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val pattern: String,
    val blockType: String, // Number, SipUri, Prefix, Anonymous
    val label: String = "Blocked Caller",
    val createdAt: Long = System.currentTimeMillis()
)
