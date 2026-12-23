package app.netlify.ringiva.sip

enum class CallState {
    IDLE,
    DIALING,
    RINGING,
    INCOMING,
    CONNECTED,
    ON_HOLD,
    DISCONNECTED
}

enum class CallQualityRating {
    EXCELLENT,
    GOOD,
    FAIR,
    POOR,
    UNAVAILABLE
}

/**
 * In-call label for a measured rating (v1.1.27: the rating was
 * computed from real RTCP samples but displayed nowhere). Null
 * for UNAVAILABLE — before the first real sample the UI shows
 * nothing, never a guessed quality.
 */
fun CallQualityRating.labelOrNull(): String? = when (this) {
    CallQualityRating.EXCELLENT -> "Excellent"
    CallQualityRating.GOOD -> "Good"
    CallQualityRating.FAIR -> "Fair"
    CallQualityRating.POOR -> "Poor"
    CallQualityRating.UNAVAILABLE -> null
}

/**
 * Measured call quality. Every measured field is nullable: null means
 * "no real sample yet" and the call-quality view renders it as "—".
 * Previously these fields carried fabricated defaults (0.0% loss,
 * 1.2 ms jitter, 24 ms RTT, "Opus (48 kHz)" / "64 kbps") and -1
 * sentinels, so the screen showed fake numbers before any RTCP
 * sample arrived. The stats poll (SipCallDelegate) fills them with
 * live RTCP values once media is active.
 *
 * isEncrypted is tri-state: true = SRTP negotiated, false = plain RTP,
 * null = not determined yet (renders "Unknown", never "Unencrypted").
 * rating defaults to UNAVAILABLE until the first sample is rated.
 */
data class CallQualityStats(
    val codec: String? = null,
    val bitrate: String? = null,
    val packetLossPct: Float? = null,
    val jitterMs: Float? = null,
    val rttMs: Long? = null,
    val rtpStatus: String = "Active (Bidirectional)",
    val networkType: String = "Wi-Fi",
    val audioRoute: String = "Earpiece",
    val isEncrypted: Boolean? = null,
    val encryptionType: String? = null,
    val rating: CallQualityRating = CallQualityRating.UNAVAILABLE
)

data class ActiveCallSession(
    val callId: String,
    val remoteName: String,
    val remoteNumber: String,
    val remoteSipUri: String,
    val accountName: String,
    val isIncoming: Boolean,
    val state: CallState = CallState.IDLE,
    val startTimeMs: Long = 0L,
    val connectTimeMs: Long = 0L,
    val durationSeconds: Long = 0L,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isBluetoothOn: Boolean = false,
    val isOnHold: Boolean = false,
    val isRecording: Boolean = false,
    val recordingDurationMs: Long = 0L,
    // DND silence (phone-like DND, rejectCalls=false): the call came
    // through, but it must not ring, vibrate, wake the screen or
    // pop up full-screen — a silent notification only. The flag
    // travels with the session so every downstream alert path
    // (ringtone, notification, full-screen launch, wake lock) can
    // honour it. False for normal calls and for DND-rejected calls
    // (those never become a session).
    val isDndSilenced: Boolean = false,
    val stats: CallQualityStats = CallQualityStats()
)
