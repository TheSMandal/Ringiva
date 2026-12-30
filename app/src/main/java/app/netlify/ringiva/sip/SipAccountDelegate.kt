package app.netlify.ringiva.sip

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.netlify.ringiva.data.RingivaDatabase
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.data.preferences.DndConfig
import app.netlify.ringiva.data.preferences.RingivaPreferences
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

            val accountStatusCode = try { ai.regStatus?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
            val callbackStatusCode = try { prm.code?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
            val regLastErr = try { ai.regLastErr } catch (_: Throwable) { 0 }
            val callbackStatus = try { prm.status } catch (_: Throwable) { 0 }
            // FIX (1.1.23, DialDuo 10a8b87): AccountInfo can report a
            // zero/empty registration state for a callback that itself
            // carries the real SIP code (notably auth failures). Use
            // the callback code as the fallback so the badge and the
            // auth-failed no-retry rule see the truth instead of a
            // misleading "Unregistered". regLastErr/prm.status are
            // PJSIP error values, logged for diagnosis; when regLastErr
            // is zero, prm.status is the fallback error value.
            val statusCode = if (accountStatusCode != 0) accountStatusCode else callbackStatusCode
            val effectiveLastErr = if (regLastErr != 0) regLastErr else callbackStatus
            val statusText = ai.regStatusText?.takeIf { it.isNotBlank() }
                ?: try { prm.reason ?: "" } catch (_: Throwable) { "" }
            val isActive = ai.regIsActive

            log(
                "onRegState: Account $accountId code=$statusCode accountCode=$accountStatusCode " +
                    "callbackCode=$callbackStatusCode lastErr=$effectiveLastErr reason=$statusText active=$isActive",
                false
            )

            val statusStr = app.netlify.ringiva.service.RegistrationHealthPolicy
                .statusForRegistration(isActive, statusCode)

            SipEngine.setAccountStatus(accountId, statusStr)

            // FIX (1.1.17): stamp this attempt's registration event so
            // testRegistration can wait for the NEW delegate's onRegState
            // (epoch-tracked) instead of a stale status.
            SipEngine.recordRegEvent(accountId, statusStr, statusCode)

            // v1.1.26 (NAT64 chain): a carrier NAT64/SIP-ALG rewrite
            // in the REGISTER response is the signal to upgrade this
            // account to a native IPv6 NAT64 transport (once per
            // network). prm.rdata wraps native memory — copy the
            // message out as a plain String here, inside the callback.
            try {
                val wholeMsg = prm.rdata?.wholeMsg
                if (!wholeMsg.isNullOrBlank()) {
                    SipEngine.onNat64RewriteDetected(accountId, wholeMsg)
                }
            } catch (_: Throwable) {}

            // Persist registration status into Room database
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val db = RingivaDatabase.getInstance(appContext)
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
        // FIX (1.1.23, DialDuo 9788df8/f69d4fc guards): prm wraps
        // native memory; a failed callId read must not crash the PJSIP
        // callback thread. Likewise, do not construct a delegate if
        // the endpoint/audio manager are not ready. These guards wrap
        // the existing CNAP/DND/block path without restructuring it;
        // in particular there is no audioReady-style condition that
        // could discard a legitimate cold-start incoming call.
        val callId = try {
            prm.callId
        } catch (e: Throwable) {
            log("onIncomingCall: could not read callId: ${e.message}", true)
            return
        }
        if (!SipEngine.isReadyForIncomingCall()) {
            log("onIncomingCall: engine not ready for callId=$callId account $accountId", true)
            return
        }
        log("onIncomingCall received from PJSIP: callId=$callId for account $accountId", false)
        val incomingStartTimeMs = System.currentTimeMillis()

        // CNAP: read the network-provided caller name from the INVITE
        // headers (P-Asserted-Identity / Remote-Party-ID) NOW.
        // prm.rdata wraps native memory that may be freed once this
        // callback returns — the work below is posted async to the
        // pjsip thread — so copy the name out as a plain String here.
        // Null when the provider sends no name (Alliance sends none),
        // and nothing is faked: the caller then falls back to the
        // From name / formatted +91 number.
        val networkDisplayName = try {
            app.netlify.ringiva.data.SipUriUtils.extractNetworkDisplayName(prm.rdata?.wholeMsg)
        } catch (_: Throwable) {
            null
        }

        var createdCall: SipCallDelegate? = null
        try {
            val call = SipCallDelegate(
                acct = this,
                callId = callId,
                callMap = callMap,
                audioManager = SipEngine.audioManager,
                log = log
            )
            createdCall = call
            callMap[callId] = call

            SipEngine.runOnPjsipThread {
                SipEngine.registerCurrentThreadEx()
                synchronized(SipEngine.pjsipLock) {
                    var sessionEstablished = false
                    try {
                        // Identity re-check: if this callId was replaced
                        // or removed before the posted block ran, this
                        // delegate no longer owns the call and must not
                        // answer/ring a different call.
                        if (callMap[callId] !== call) {
                            log("onIncomingCall: stale delegate for callId=$callId; ignoring", true)
                            return@runOnPjsipThread
                        }
                        val ci = call.info
                        val remoteUri = ci.remoteUri ?: ""
                        val remoteContact = ci.remoteContact ?: ""

                        // Resolve saved contact name from in-memory index
                        val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                        val matchedContact = resolver.resolveWithFallback(remoteUri) ?: resolver.resolveWithFallback(remoteContact)
                        val identity = app.netlify.ringiva.data.SipUriUtils.buildIdentity(
                            rawName = remoteContact,
                            rawNumberOrUri = remoteUri,
                            accountName = accountEntity.accountName,
                            resolvedContactName = matchedContact?.name,
                            networkDisplayName = networkDisplayName
                        )

                        // DND decision (phone-like DND, user 2026-12-02):
                        // rejectCalls=false (default) = SILENCE, not
                        // rejection — the call comes through silently
                        // (no ringtone/vibration, no full-screen, no
                        // wake; silent notification only; unanswered =
                        // Missed). rejectCalls=true = 486 Busy Here.
                        // Blocked numbers always win over DND.
                        val dndConfig = try {
                            RingivaPreferences.getInstance(appContext).dndConfig.value
                        } catch (_: Throwable) {
                            null
                        }
                        val dndSilenced = isDndSilenced(dndConfig, matchedContact, remoteUri, remoteContact)
                        val session = ActiveCallSession(
                            callId = callId.toString(),
                            remoteName = identity.displayName,
                            remoteNumber = identity.displayNumber.ifBlank { identity.displayName },
                            remoteSipUri = remoteUri,
                            accountName = accountEntity.accountName,
                            isIncoming = true,
                            state = CallState.INCOMING,
                            startTimeMs = incomingStartTimeMs,
                            isDndSilenced = dndSilenced,
                            stats = CallQualityStats(
                                codec = "Negotiating...",
                                packetLossPct = null,
                                jitterMs = null,
                                rttMs = null,
                                rtpStatus = "180 Ringing (Incoming Alert)",
                                networkType = "Unknown",
                                audioRoute = "Unknown"
                            )
                        )
                        // Phantom-ring guard (v1.1.28): caller-ID
                        // resolution above can wait on the database.
                        // If the caller hung up meanwhile, record a
                        // Missed call and alert nothing — no 180, no
                        // session, no service, no Telecom report.
                        if (!call.isAliveForIncomingRing(checkNativeState = true)) {
                            log("Incoming call $callId ended before ringing; recording Missed without alerting", false)
                            insertMissedCallRecord(session, call)
                            return@runOnPjsipThread
                        }
                        // FIX (1.1.25, R-04): no call-waiting guard
                        // existed — a second INVITE rang over a live
                        // call and answering orphaned call #1 with the
                        // mic live and no UI. Ringiva has one call UI,
                        // so while any session is live the new call is
                        // answered 486 Busy Here and recorded Missed.
                        if (CallBusyPolicy.shouldBusyRejectIncoming(
                                activeCallId = SipEngine.activeCall.value?.callId,
                                incomingCallId = SipEngine.incomingCall.value?.callId,
                                newCallId = callId.toString()
                            )
                        ) {
                            log("Incoming call $callId while another call is live: answering 486 Busy Here", false)
                            try {
                                val busyPrm = CallOpParam().apply {
                                    statusCode = pjsip_status_code.PJSIP_SC_BUSY_HERE
                                }
                                call.hangup(busyPrm)
                            } catch (e: Throwable) {
                                log("Failed to answer 486 Busy Here: ${e.message}", true)
                            }
                            insertBlockedCallRecord(identity, remoteUri, "Busy")
                            return@runOnPjsipThread
                        }
                        val blockReason = resolveBlockReason(remoteUri, remoteContact, matchedContact, dndConfig)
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
                        // Blocked-list lookup can also wait (bounded
                        // 2 s): re-check before telling the caller we
                        // are ringing or publishing any alert state.
                        if (!call.isAliveForIncomingRing(checkNativeState = true)) {
                            log("Incoming call $callId ended during blocked/DND checks; recording Missed without alerting", false)
                            insertMissedCallRecord(session, call)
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

                        // Final setup gate: a CANCEL can land while
                        // the 180 answer is being sent. Only a call
                        // still incoming/early may publish a session.
                        if (!call.isAliveForIncomingRing(checkNativeState = true)) {
                            log("Incoming call $callId ended before alert publish; recording Missed without alerting", false)
                            insertMissedCallRecord(session, call)
                            return@runOnPjsipThread
                        }

                        sessionEstablished = true
                        Handler(Looper.getMainLooper()).post {
                            // Last race window: disconnect may have
                            // been observed after setup finished but
                            // before this main-thread publish ran.
                            // Publish/alert only if still alive; the
                            // wake lock is taken by
                            // setIncomingCallSession after this gate
                            // (and never for a DND-silenced call).
                            if (!call.isAliveForIncomingRing(checkNativeState = false)) {
                                log("Incoming call $callId ended before main-thread publish; recording Missed without alerting", false)
                                insertMissedCallRecord(session, call)
                                SipEngine.releaseIncomingWakeLock()
                                return@post
                            }
                            SipEngine.setIncomingCallSession(session)
                            // Alert background service and Telecom.
                            // Silenced calls skip the Telecom report:
                            // addNewIncomingCall would show the system's
                            // full-screen incoming UI — the silent
                            // notification (built by VoipCallService from
                            // the silenced flag) is the only alert.
                            app.netlify.ringiva.service.VoipCallService.startServiceForIncomingCall(
                                appContext,
                                callId.toString(),
                                identity.displayNumber.ifBlank { identity.displayName },
                                identity.displayName,
                                accountEntity.accountName,
                                dndSilenced
                            )
                            if (!dndSilenced) {
                                app.netlify.ringiva.telecom.TelecomManagerHelper.reportIncomingCall(
                                    appContext,
                                    identity.displayNumber.ifBlank { identity.displayName },
                                    identity.displayName,
                                    callId
                                )
                            }
                        }
                    } catch (e: Throwable) {
                        log("Error handling incoming call: ${e.message}", true)
                        // Remove only our own mapping, and only when no
                        // ringing session was established. If a session
                        // exists, the delegate must stay reachable for
                        // answer/reject/disconnect.
                        if (!sessionEstablished && callMap[callId] === call) {
                            callMap.remove(callId)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            log("onIncomingCall exception: ${e.message}", true)
            val call = createdCall
            if (call != null && callMap[callId] === call) {
                callMap.remove(callId)
            }
        }
    }

    /**
     * B6: returns "Blocked" or "DND" when this incoming call must be
     * rejected with 486 Busy Here before any ringing, or null when it
     * may proceed. Blocked always wins over DND. DND rejects ONLY when
     * the user switched "Directly Reject (Busy Here 486)" on
     * (rejectCalls=true); with rejectCalls=false (default) a DND call
     * is NOT rejected — it comes through silenced instead (see
     * [isDndSilenced]). The favourites exception applies only when
     * allowFavorites is on.
     */
    private fun resolveBlockReason(
        remoteUri: String,
        remoteContact: String,
        matchedContact: ContactEntity?,
        dndConfig: DndConfig?
    ): String? {
        if (isBlockedCaller(remoteUri, remoteContact)) return "Blocked"
        if (isDndActive(dndConfig)) {
            // DND allow-favourites exception: a favourite contact still rings.
            if (dndConfig?.allowFavorites == true && (matchedContact?.isFavorite == true || isFavoriteCaller(remoteUri, remoteContact))) return null
            if (dndConfig?.rejectCalls == true) return "DND"
            // Silence mode: let the call through silenced.
            return null
        }
        return null
    }

    /**
     * Phone-like DND silence (user decision, 2026-12-02): DND is
     * active, rejectCalls is OFF (default), and the caller is not a
     * favourite (when allowFavorites is on). The call is let through
     * with isDndSilenced=true on the session: no ringtone/vibration
     * (per the silenceRingtone/silenceVibration flags), no
     * full-screen UI, no screen wake, silent notification only. If
     * unanswered it is recorded as a Missed call by the engine's
     * normal disconnect path — never "Rejected"/486.
     */
    private fun isDndSilenced(
        dndConfig: DndConfig?,
        matchedContact: ContactEntity?,
        remoteUri: String = "",
        remoteContact: String = ""
    ): Boolean {
        if (!isDndActive(dndConfig)) return false
        if (dndConfig?.rejectCalls == true) return false
        if (dndConfig?.allowFavorites == true && (matchedContact?.isFavorite == true || isFavoriteCaller(remoteUri, remoteContact))) return false
        return true
    }

    /**
     * B6: matches the caller against every stored blocked entry,
     * honouring its blockType (Number / SipUri / Prefix / Anonymous).
     * The Room query runs with a short timeout and the call is allowed
     * through (fail-open) on timeout/error, so a slow database can
     * never drop legitimate calls. This runs on the PJSIP thread, so
     * the wait is bounded (2 s) and never indefinite.
     */
    private fun isFavoriteCaller(remoteUri: String, remoteContact: String): Boolean = try {
        val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
        resolver.isFavoriteCaller(remoteUri) || resolver.isFavoriteCaller(remoteContact)
    } catch (_: Throwable) { false }

    private fun isBlockedCaller(remoteUri: String, remoteContact: String): Boolean {
        val blocked = try {
            runBlocking {
                withTimeoutOrNull(2000L) {
                    RingivaDatabase.getInstance(appContext).blockedNumberDao().getAllBlockedList()
                }
            }
        } catch (e: Throwable) {
            log("Blocked-list lookup failed (${e.message}); allowing call", true)
            null
        } ?: return false
        if (blocked.isEmpty()) return false

        // FIX (1.1.25, M-05): canonical matching — +91/91/0/bare
        // presentations of the same number all match; prefix rules
        // match across country-code presentation; short codes are
        // guarded against false blocks.
        return app.netlify.ringiva.data.BlockedMatcher.isBlocked(
            blocked.map { it.pattern to it.blockType }, remoteUri, remoteContact
        )
    }

    /**
     * B6: DND is active when enabled, and — when a schedule is set —
     * only inside the configured window (overnight windows wrap past
     * midnight). The config is read once per incoming call by the
     * caller and passed in; a null config treats DND as off.
     */
    private fun isDndActive(config: DndConfig?): Boolean {
        val c = config ?: return false
        if (!c.isEnabled) return false
        if (!c.scheduled) return true
        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val startMinutes = c.startHour * 60 + c.startMinute
        val endMinutes = c.endHour * 60 + c.endMinute
        if (startMinutes == endMinutes) return true
        return if (startMinutes < endMinutes) {
            nowMinutes in startMinutes until endMinutes
        } else {
            nowMinutes >= startMinutes || nowMinutes < endMinutes
        }
    }

    /**
     * Caller hung up before any alert was published (v1.1.28
     * phantom-ring guard). Disconnect handling cannot record this
     * call from a session that was never published, so record the
     * Missed entry here — exactly once via the engine history claim
     * shared with disconnect/reject handling.
     */
    private fun insertMissedCallRecord(
        session: ActiveCallSession,
        call: SipCallDelegate
    ) {
        val key = "${session.callId}-${session.startTimeMs}"
        if (!SipEngine.claimCallHistoryRecord(key)) return
        val (statusCode, reason) = call.finalStatusForHistory()
        val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
        val finalName = app.netlify.ringiva.data.SipUriUtils.historyStoreName(
            session.remoteName,
            session.remoteNumber,
            resolver.resolveExact(session.remoteNumber)?.name
        )
        val record = CallRecordEntity(
            callerName = finalName,
            callerNumber = session.remoteNumber,
            sipUri = session.remoteSipUri,
            accountName = session.accountName,
            callType = "Missed",
            timestamp = session.startTimeMs,
            durationSeconds = 0,
            sipResponse = when {
                statusCode > 0 && reason.isNotBlank() -> "$statusCode $reason"
                statusCode > 0 -> statusCode.toString()
                else -> "Caller hung up before answer"
            }
            // transport/codec/network keep honest "Unknown"
            // defaults: nothing was measured for a call that never
            // rang.
        )
        CoroutineScope(Dispatchers.IO).launch {
            try {
                RingivaDatabase.getInstance(appContext).callRecordDao().insertCall(record)
                log("Persisted missed-call history entry for ${record.callerNumber}", false)
            } catch (e: Exception) {
                log("Failed to persist missed-call record: ${e.message}", true)
            }
        }
    }

    /**
     * B6: blocked/DND calls never create a session, so the engine's
     * normal disconnect-history path (which needs a session) writes
     * nothing for them. Insert the rejected-call record here instead,
     * mirroring SipEngine.rejectIncomingCall's record shape.
     */
    private fun insertBlockedCallRecord(
        identity: app.netlify.ringiva.data.SipUriUtils.CallerIdentity,
        remoteUri: String,
        reason: String
    ) {
        val record = CallRecordEntity(
            callerName = identity.displayName,
            callerNumber = identity.displayNumber.ifBlank { identity.displayName },
            sipUri = remoteUri,
            accountName = accountEntity.accountName,
            // A busy-rejected second call is a Missed call (the user
            // never saw it ring); blocked/DND stay Rejected.
            callType = if (reason == "Busy") "Missed" else "Rejected",
            timestamp = System.currentTimeMillis(),
            durationSeconds = 0,
            sipResponse = when (reason) {
                "Blocked" -> "486 Busy Here (Blocked number)"
                "Busy" -> "486 Busy Here (another call in progress)"
                else -> "486 Busy Here (DND)"
            }
        )
        CoroutineScope(Dispatchers.IO).launch {
            try {
                RingivaDatabase.getInstance(appContext).callRecordDao().insertCall(record)
                log("Persisted blocked-call history entry ($reason) for ${record.callerNumber}", false)
            } catch (e: Exception) {
                log("Failed to persist blocked-call record: ${e.message}", true)
            }
        }
    }
}
