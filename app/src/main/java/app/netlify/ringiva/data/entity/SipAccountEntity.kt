package app.netlify.ringiva.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sip_accounts")
data class SipAccountEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val accountName: String,
    val sipUsername: String,
    val authUsername: String,
    val passwordEncrypted: String,
    val sipDomain: String,
    val registrar: String = "",
    val sipServer: String = "",
    val sipProxy: String = "",
    val outboundProxy: String = "",
    val sipPort: Int = 5060,
    val displayName: String = "",
    val callerId: String = "",
    val transport: String = "UDP", // UDP, TCP, TLS
    val isDefault: Boolean = false,
    val isEnabled: Boolean = true,

    // Advanced options
    val regInterval: Int = 3600,
    val regExpiry: Int = 3600,
    val regRetry: Int = 60,
    val sipOutbound: Boolean = false,
    val rport: Boolean = true,
    val keepAlive: Boolean = true,
    val stunServer: String = "stun.l.google.com:19302",
    val iceEnabled: Boolean = false,
    val turnServer: String = "",
    val natTraversal: String = "STUN",
    val dnsSrv: Boolean = true,
    val ipVersion: String = "IPv4", // IPv4, IPv6, Dual
    val userAgent: String = "Ringiva/1.0 (Android)",
    val localSipPort: Int = 5060,
    val rtpPortStart: Int = 4000,
    val rtpPortEnd: Int = 4050,

    // Real-time runtime status
    val status: String = "Disabled", // Registered, Registering, Registration Failed, Disabled
    val lastError: String? = null,
    val lastResponseCode: Int = 0,
    val lastRegisteredAt: Long = 0L
)
