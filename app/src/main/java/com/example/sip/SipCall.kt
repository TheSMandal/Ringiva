package com.example.sip

enum class CallState {
    IDLE,
    DIALING,
    RINGING,
    INCOMING,
    CONNECTED,
    ON_HOLD,
    TRANSFERRING,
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
    val stats: CallQualityStats = CallQualityStats()
)
