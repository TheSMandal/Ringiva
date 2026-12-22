package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// v1.1.25 (audit M-25): honest defaults. The old defaults invented
// "200 OK" / UDP / G.711 μ-law (PCMU) / Wi-Fi for rows that never
// measured any of them (blocked/DND records showed a codec and a
// network that never existed). Unmeasured is "Unknown" now; real
// values are written explicitly by the engine paths that know them.
// Retention: NO automatic deletion (recorded choice) — history is
// the user's record; only the user's own delete/clear removes rows.
// Indexes keep the unbounded history scroll/search fast.
@Entity(
    tableName = "call_history",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["callerNumber"])
    ]
)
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
    val sipResponse: String = "Unknown",
    val transport: String = "Unknown",
    val codec: String = "Unknown",
    val networkType: String = "Unknown"
)
