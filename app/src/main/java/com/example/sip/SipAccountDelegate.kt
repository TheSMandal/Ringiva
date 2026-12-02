package com.example.sip

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.data.VoiphoneDatabase
import com.example.data.entity.CallRecordEntity
import com.example.data.entity.ContactEntity
import com.example.data.entity.SipAccountEntity
import com.example.data.preferences.VoiphonePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.pjsip.pjsua2.*
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

class SipAccountDelegate(
    val accountId: Long,
    val accountEntity: SipAccountEntity,
    private val appContext: Context,
    private val callMap: ConcurrentHashMap<Int, SipCallDelegate>,
    private val log: (String, Boolean) -> Unit
) : Account() {

    override fun onRegState(prm: OnRegStateParam) {
        SipEngine.registerCurrentThreadEx()
        try {
            val ai = try { info } catch (e: Throwable) {
                log("Account $accountId info retrieval failed: ${e.message}", true)
                return
            } ?: return

            val statusCode = try { ai.regStatus?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
            val statusText = ai.regStatusText ?: ""
            val isActive = ai.regIsActive

            log("onRegState: Account $accountId code=$statusCode reason=$statusText active=$isActive", false)

            val statusStr = when {
                isActive || statusCode in 200..299 -> "Registered"
                statusCode in 100..199 -> "Registering"
                statusCode == 401 || statusCode == 403 -> "Authentication Failed"
                statusCode == 408 -> "Request Timeout"
                statusCode in 500..599 -> "Server Error ($statusCode)"
                statusCode >= 300 -> "Registration Failed ($statusCode)"
                else -> "Unregistered"
            }

            SipEngine.setAccountStatus(accountId, statusStr)

            // Persist registration status into Room database
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val db = VoiphoneDatabase.getInstance(appContext)
                    db.sipAccountDao().updateRegistrationStatus(
                        id = accountId,
                        status = statusStr,
                        error = if (statusStr == "Registered") null else statusText,
                        code = statusCode,
                        timestamp = System.currentTimeMillis()
                    )
                } catch (e: Exception) {
                    log("Failed to update account reg status in DB: ${e.message}", true)
                }
            }
        } catch (e: Throwable) {
            log("onRegState error for account $accountId: ${e.message}", true)
        }
    }

    override fun onIncomingCall(prm: OnIncomingCallParam) {
        SipEngine.registerCurrentThreadEx()
        val callId = prm.callId
        log("onIncomingCall received from PJSIP: callId=$callId for account $accountId", false)

        try {
            val call = SipCallDelegate(
                acct = this,
                callId = callId,
                callMap = callMap,
                audioManager = SipEngine.audioManager,
                log = log
            )
            callMap[callId] = call

            SipEngine.runOnPjsipThread {
                SipEngine.registerCurrentThreadEx()
                synchronized(SipEngine.pjsipLock) {
                    try {
                        val ci = call.info
                        val remoteUri = ci.remoteUri ?: ""
                        val remoteContact = ci.remoteContact ?: ""

                        // Resolve saved contact name from in-memory index
                        val resolver = com.example.data.CallerIdResolver.getInstance(appContext)
                        val matchedContact = resolver.resolve(remoteUri) ?: resolver.resolve(remoteContact)
                        val identity = com.example.data.SipUriUtils.buildIdentity(
                            rawName = remoteContact,
                            rawNumberOrUri = remoteUri,
                            accountName = accountEntity.accountName,
                            resolvedContactName = matchedContact?.name
                        )

                        // B6: enforce Blocked Numbers + DND BEFORE any ringing or
                        // alerting. No 180 Ringing, no session, no ringtone, no
                        // Telecom report for a blocked/DND call — answer
                        // 486 Busy Here instead and record it as rejected.
                        // The call stays in callMap: onCallState(DISCONNECTED)
                        // removes it and deletes the native object, exactly
                        // like any other ended call.
                        val blockReason = resolveBlockReason(remoteUri, remoteContact, matchedContact)
                        if (blockReason != null) {
                            log("Incoming call from $remoteUri rejected ($blockReason): answering 486 Busy Here", false)
                            try {
                                val busyPrm = CallOpParam().apply {
                                    statusCode = pjsip_status_code.PJSIP_SC_BUSY_HERE
                                }
                                call.hangup(busyPrm)
                            } catch (e: Throwable) {
                                log("Failed to answer 486 Busy Here: ${e.message}", true)
                            }
                            insertBlockedCallRecord(identity, remoteUri, blockReason)
                            return@runOnPjsipThread
                        }

                        // Answer with 180 Ringing to notify the caller we are alerting
                        val ringPrm = CallOpParam().apply {
                            statusCode = pjsip_status_code.PJSIP_SC_RINGING
                        }
                        try {
                            call.answer(ringPrm)
                        } catch (e: Throwable) {
                            log("Failed to answer 180 Ringing: ${e.message}", true)
                        }

                        val session = ActiveCallSession(
                            callId = callId.toString(),
                            remoteName = identity.displayName,
                            remoteNumber = identity.displayNumber.ifBlank { identity.displayName },
                            remoteSipUri = remoteUri,
                            accountName = accountEntity.accountName,
                            isIncoming = true,
                            state = CallState.INCOMING,
                            startTimeMs = System.currentTimeMillis(),
                            stats = CallQualityStats(
                                codec = "Negotiating...",
                                bitrate = "64 kbps",
                                packetLossPct = 0.0f,
                                jitterMs = 1.0f,
                                rttMs = 25L,
                                rtpStatus = "180 Ringing (Incoming Alert)",
                                networkType = "Wi-Fi",
                                audioRoute = "Earpiece"
                            )
                        )

                        SipEngine.acquireIncomingWakeLock()
                        Handler(Looper.getMainLooper()).post {
                            SipEngine.setIncomingCallSession(session)
                            // Alert background service and Telecom
                            com.example.service.VoipCallService.startServiceForIncomingCall(
                                appContext,
                                identity.displayNumber.ifBlank { identity.displayName },
                                identity.displayName,
                                accountEntity.accountName
                            )
                            com.example.telecom.TelecomManagerHelper.reportIncomingCall(
                                appContext,
                                identity.displayNumber.ifBlank { identity.displayName },
                                identity.displayName,
                                callId
                            )
                        }
                    } catch (e: Throwable) {
                        log("Error handling incoming call: ${e.message}", true)
                    }
                }
            }
        } catch (e: Throwable) {
            log("onIncomingCall exception: ${e.message}", true)
        }
    }

    /**
     * B6: returns "Blocked" or "DND" when this incoming call must be
     * rejected before any ringing, or null when it may proceed.
     * Blocked always wins over the DND favourites exception.
     */
    private fun resolveBlockReason(
        remoteUri: String,
        remoteContact: String,
        matchedContact: ContactEntity?
    ): String? {
        if (isBlockedCaller(remoteUri, remoteContact)) return "Blocked"
        if (isDndActive()) {
            // DND allow-favourites exception: a favourite contact still rings.
            if (matchedContact?.isFavorite == true) return null
            return "DND"
        }
        return null
    }

    /**
     * B6: matches the caller against every stored blocked entry,
     * honouring its blockType (Number / SipUri / Prefix / Anonymous).
     * The Room query runs with a short timeout and the call is allowed
     * through (fail-open) on timeout/error, so a slow database can
     * never drop legitimate calls. This runs on the PJSIP thread, so
     * the wait is bounded (2 s) and never indefinite.
     */
    private fun isBlockedCaller(remoteUri: String, remoteContact: String): Boolean {
        val blocked = try {
            runBlocking {
                withTimeoutOrNull(2000L) {
                    VoiphoneDatabase.getInstance(appContext).blockedNumberDao().getAllBlockedList()
                }
            }
        } catch (e: Throwable) {
            log("Blocked-list lookup failed (${e.message}); allowing call", true)
            null
        } ?: return false
        if (blocked.isEmpty()) return false

        val remoteUser = com.example.data.SipUriUtils.extractUserOrNumber(remoteUri)
            .ifBlank { com.example.data.SipUriUtils.extractUserOrNumber(remoteContact) }
        val remoteDigits = com.example.data.SipUriUtils.normalizePhoneNumber(remoteUser)
        val remoteLower = remoteUri.lowercase()
        val userLower = remoteUser.lowercase()

        return blocked.any { entry ->
            val pattern = entry.pattern.trim()
            if (pattern.isEmpty()) return@any false
            when (entry.blockType) {
                "Prefix" -> {
                    val prefixDigits = com.example.data.SipUriUtils.normalizePhoneNumber(pattern)
                    if (prefixDigits.isNotEmpty() && remoteDigits.isNotEmpty()) {
                        remoteDigits.startsWith(prefixDigits)
                    } else {
                        userLower.startsWith(pattern.lowercase())
                    }
                }
                "SipUri" -> {
                    val cleanPattern = pattern
                        .removePrefix("sip:").removePrefix("sips:").lowercase()
                    userLower == cleanPattern ||
                        remoteLower.removePrefix("sip:").removePrefix("sips:")
                            .substringBefore(";") == cleanPattern
                }
                "Anonymous" -> remoteUser.isBlank() ||
                    remoteUser.equals("anonymous", ignoreCase = true) ||
                    remoteUser.equals("unknown", ignoreCase = true) ||
                    remoteUser.equals("withheld", ignoreCase = true) ||
                    remoteUser.equals("private", ignoreCase = true)
                else -> { // "Number" and any unknown type: exact match
                    (remoteDigits.isNotEmpty() &&
                        remoteDigits == com.example.data.SipUriUtils.normalizePhoneNumber(pattern)) ||
                        userLower == pattern.lowercase()
                }
            }
        }
    }

    /**
     * B6: DND is active when enabled, and — when a schedule is set —
     * only inside the configured window (overnight windows wrap past
     * midnight). Read synchronously from SharedPreferences; a read
     * failure treats DND as off.
     */
    private fun isDndActive(): Boolean {
        val config = try {
            VoiphonePreferences(appContext).dndConfig.value
        } catch (e: Throwable) {
            log("DND config read failed (${e.message}); DND treated as off", true)
            return false
        }
        if (!config.isEnabled) return false
        if (!config.scheduled) return true
        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val startMinutes = config.startHour * 60 + config.startMinute
        val endMinutes = config.endHour * 60 + config.endMinute
        if (startMinutes == endMinutes) return true
        return if (startMinutes < endMinutes) {
            nowMinutes in startMinutes until endMinutes
        } else {
            nowMinutes >= startMinutes || nowMinutes < endMinutes
        }
    }

    /**
     * B6: blocked/DND calls never create a session, so the engine's
     * normal disconnect-history path (which needs a session) writes
     * nothing for them. Insert the rejected-call record here instead,
     * mirroring SipEngine.rejectIncomingCall's record shape.
     */
    private fun insertBlockedCallRecord(
        identity: com.example.data.SipUriUtils.CallerIdentity,
        remoteUri: String,
        reason: String
    ) {
        val record = CallRecordEntity(
            callerName = identity.displayName,
            callerNumber = identity.displayNumber.ifBlank { identity.displayName },
            sipUri = remoteUri,
            accountName = accountEntity.accountName,
            callType = "Rejected",
            timestamp = System.currentTimeMillis(),
            durationSeconds = 0,
            sipResponse = if (reason == "Blocked") {
                "486 Busy Here (Blocked number)"
            } else {
                "486 Busy Here (DND)"
            }
        )
        CoroutineScope(Dispatchers.IO).launch {
            try {
                VoiphoneDatabase.getInstance(appContext).callRecordDao().insertCall(record)
                log("Persisted blocked-call history entry ($reason) for ${record.callerNumber}", false)
            } catch (e: Exception) {
                log("Failed to persist blocked-call record: ${e.message}", true)
            }
        }
    }
}
