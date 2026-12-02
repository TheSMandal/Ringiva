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

data class CallQualityStats(
    val codec: String = "Opus (48 kHz)",
    val bitrate: String = "64 kbps",
    val packetLossPct: Float = 0.0f,
    val jitterMs: Float = 1.2f,
    val rttMs: Long = 24L,
    val rtpStatus: String = "Active (Bidirectional)",
    val networkType: String = "Wi-Fi",
    val audioRoute: String = "Earpiece",
    val isEncrypted: Boolean = true,
    val encryptionType: String = "TLS / SRTP (AES-128)",
    val rating: CallQualityRating = CallQualityRating.EXCELLENT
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
