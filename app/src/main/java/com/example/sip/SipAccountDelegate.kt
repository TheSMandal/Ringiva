package com.example.sip

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.data.VoiphoneDatabase
import com.example.data.entity.SipAccountEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.pjsip.pjsua2.*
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
}
