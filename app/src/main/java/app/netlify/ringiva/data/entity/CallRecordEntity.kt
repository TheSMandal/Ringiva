package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "call_history")
data class CallRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val callerName: String,
    val callerNumber: String,
    val sipUri: String,
    val accountName: String,
    val callType: String, // Incoming, Outgoing, Missed, Rejected, Failed
    val timestamp: Long,
    val durationSeconds: Long = 0,
    val sipResponse: String = "200 OK",
    val transport: String = "UDP",
    val codec: String = "G.711 μ-law (PCMU)",
    val networkType: String = "Wi-Fi"
)
