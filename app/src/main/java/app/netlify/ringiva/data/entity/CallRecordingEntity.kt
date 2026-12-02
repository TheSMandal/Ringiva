package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "call_recordings")
data class CallRecordingEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val callerName: String,
    val callerNumber: String,
    val filePath: String,
    val durationMs: Long,
    val timestamp: Long,
    val direction: String, // Incoming, Outgoing
    val sipAccount: String,
    val fileSize: Long = 0
)
