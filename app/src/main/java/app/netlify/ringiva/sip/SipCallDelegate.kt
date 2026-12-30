package app.netlify.ringiva.sip

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.pjsip.pjsua2.*
import java.util.concurrent.ConcurrentHashMap

class SipCallDelegate(
    acct: Account,
    val callId: Int = -1,
    private val callMap: ConcurrentHashMap<Int, SipCallDelegate>,
    private val audioManager: AudioManager,
    private val log: (String, Boolean) -> Unit
) : Call(acct, callId) {

    // FIX (1.1.23, DialDuo 5b41acd): atomic delete claim. The old
    // @Volatile check-then-set let two threads both pass and both call
    // the native delete.
    private val deleteClaimed = java.util.concurrent.atomic.AtomicBoolean(false)

    // Phantom-ring guard (v1.1.28): disconnect is terminal for this
    // delegate. The flag is set before engine disconnect handling so
    // an async incoming-setup/main-thread publish that was already
    // queued can see that the caller is gone. A reused PJSIP call id
    // gets a different delegate, so this cannot poison the next call.
    @Volatile
    private var disconnectObserved: Boolean = false

    @Volatile
    private var lastInviteStateName: String? = null

    val hasDisconnected: Boolean
        get() = disconnectObserved

    /**
     * True only while this exact delegate may still start/continue
     * an incoming alert. [checkNativeState] is used on the PJSIP
     * thread during setup (where a CANCEL may have landed natively
     * before its callback ran); main/service paths use the observed
     * state instead of touching native call info off-thread.
     */
    fun isAliveForIncomingRing(checkNativeState: Boolean): Boolean {
        val inviteStateName = if (checkNativeState) {
            try {
                SipEngine.registerCurrentThreadEx()
                info?.state?.toString()
            } catch (_: Throwable) {
                null
            }
        } else {
            // A delegate created by onIncomingCall is incoming until
            // a callback reports otherwise.
            lastInviteStateName ?: "PJSIP_INV_STATE_INCOMING"
        }
        return IncomingCallLivenessPolicy.canStartRinging(
            isCurrentDelegate = callMap[callId] === this,
            disconnectObserved = disconnectObserved,
            inviteStateName = inviteStateName
        )
    }

    /** Real final SIP status for a caller-gone history record, when
     *  PJSIP still exposes it; (0, "") when it does not. */
    fun finalStatusForHistory(): Pair<Int, String> = try {
        SipEngine.registerCurrentThreadEx()
        val ci = info
        val code = try { ci?.lastStatusCode?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
        code to (ci?.lastReason ?: "")
    } catch (_: Throwable) {
        0 to ""
    }

    val effectiveCallId: Int
        get() {
            if (deleteClaimed.get()) return callId
            return try {
                val realId = id
                if (realId >= 0) realId else callId
            } catch (_: Throwable) {
                callMap.entries.firstOrNull { it.value === this }?.key ?: callId
            }
        }

    override fun delete() {
        disconnectObserved = true
        if (!deleteClaimed.compareAndSet(false, true)) return
        try {
            super.delete()
        } catch (t: Throwable) {
            log("SipCallDelegate.delete exception: ${t.message}", true)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioWatchdogActive = false
    private var detectedCodec: String? = null

    private val audioWatchdog = object : Runnable {
        override fun run() {
            if (!audioWatchdogActive) return
            try {
                val curMode = audioManager.mode
                if (curMode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                if (audioManager.isMicrophoneMute && SipEngine.activeCall.value?.isMuted != true) {
                    audioManager.isMicrophoneMute = false
                }
            } catch (e: Throwable) {
                log("Audio watchdog error: ${e.message}", true)
            }
            if (audioWatchdogActive) mainHandler.postDelayed(this, 700L)
        }
    }

    private fun startAudioWatchdog() {
        if (audioWatchdogActive) return
        audioWatchdogActive = true
        mainHandler.post(audioWatchdog)
    }

    private fun stopAudioWatchdog() {
        if (!audioWatchdogActive) return
        audioWatchdogActive = false
        mainHandler.removeCallbacks(audioWatchdog)
    }

    // ---- Real call stats (M1): poll PJSIP RTCP counters, never hardcode ----
    private var statsPollActive = false
    private var lastTxBytes: Long = -1L
    private var lastPollMs: Long = 0L

    private val statsPollRunnable = object : Runnable {
        override fun run() {
            if (!statsPollActive) return
            // Reads must happen on a PJSIP-registered thread.
            SipEngine.runOnPjsipThread { pollCallStatsOnce() }
            mainHandler.postDelayed(this, 1500L)
        }
    }

    private fun startStatsPoll() {
        if (statsPollActive) return
        statsPollActive = true
        lastTxBytes = -1L
        lastPollMs = 0L
        mainHandler.post(statsPollRunnable)
    }

    private fun stopStatsPoll() {
        if (!statsPollActive) return
        statsPollActive = false
        mainHandler.removeCallbacks(statsPollRunnable)
    }

    /**
     * One poll of the live audio stream: negotiated codec from StreamInfo,
     * loss/jitter/RTT from RTCP stats, bitrate from the TX byte counter delta,
     * encryption from the negotiated transport proto (RTP/SAVP = SRTP).
     * Runs on the PJSIP thread. Until the first real sample arrives the
     * session keeps its "no sample yet" values (codec "—" is only replaced
     * once StreamInfo reports one; the numeric -1 sentinels are replaced
     * only by a measured value).
     */
    private fun pollCallStatsOnce() {
        if (!statsPollActive) return
        SipEngine.registerCurrentThreadEx()
        try {
            val ci = try { info } catch (_: Throwable) { return } ?: return
            var audioIdx: Long = -1L
            for (i in 0 until ci.media.size.toInt()) {
                val mi = ci.media.get(i)
                if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE
                ) {
                    audioIdx = mi.index
                    break
                }
            }
            if (audioIdx < 0L) return
            val sinfo = try { getStreamInfo(audioIdx) } catch (_: Throwable) { null }
            val sstat = try { getStreamStat(audioIdx) } catch (_: Throwable) { null }
            if (sinfo == null && sstat == null) return

            val codecName = sinfo?.codecName?.takeIf { it.isNotBlank() }
            if (codecName != null) detectedCodec = codecName
            val clockRate = sinfo?.codecClockRate ?: 0L
            val encrypted: Boolean? = sinfo?.proto?.swigValue()?.let { proto ->
                when (proto) {
                    pjmedia_tp_proto.PJMEDIA_TP_PROTO_RTP_SAVP.swigValue() -> true
                    pjmedia_tp_proto.PJMEDIA_TP_PROTO_RTP_AVP.swigValue() -> false
                    else -> null
                }
            }

            val rtcp = sstat?.rtcp
            val rx = rtcp?.rxStat
            val tx = rtcp?.txStat
            val now = System.currentTimeMillis()

            var lossPct: Float? = null
            if (rx != null) {
                val total = rx.pkt + rx.loss
                if (total > 0L) lossPct = rx.loss.toFloat() / total.toFloat() * 100f
            }
            var jitterMs: Float? = null
            val jitterStat = rx?.jitterUsec
            if (jitterStat != null && jitterStat.n > 0) jitterMs = jitterStat.mean / 1000f
            var rttMs: Long? = null
            val rttStat = rtcp?.rttUsec
            if (rttStat != null && rttStat.n > 0 && rttStat.mean > 0) rttMs = (rttStat.mean / 1000).toLong()

            var bitrate: String? = null
            if (tx != null) {
                if (lastTxBytes >= 0L && lastPollMs > 0L) {
                    val dtSec = (now - lastPollMs) / 1000.0
                    val dBytes = tx.bytes - lastTxBytes
                    if (dtSec > 0.0 && dBytes >= 0L) {
                        val kbps = (dBytes * 8.0 / dtSec / 1000.0).toInt()
                        if (kbps > 0) bitrate = "$kbps kbps"
                    }
                }
                lastTxBytes = tx.bytes
            }
            lastPollMs = now

            val codecLabel = codecName?.let {
                if (clockRate > 0L) "$it (${clockRate / 1000} kHz)" else it
            }
            val hasSample = lossPct != null || jitterMs != null || rttMs != null
            val rating = if (!hasSample) {
                CallQualityRating.UNAVAILABLE
            } else {
                when {
                    (lossPct ?: 0f) < 1f && (jitterMs ?: 0f) < 30f && (rttMs ?: 0L) < 150L -> CallQualityRating.EXCELLENT
                    (lossPct ?: 0f) < 3f && (jitterMs ?: 0f) < 50f && (rttMs ?: 0L) < 300L -> CallQualityRating.GOOD
                    (lossPct ?: 0f) < 5f && (jitterMs ?: 0f) < 100f -> CallQualityRating.FAIR
                    else -> CallQualityRating.POOR
                }
            }

            SipEngine.updateActiveCallSession { cur ->
                var s = cur.stats
                if (codecLabel != null) s = s.copy(codec = codecLabel)
                if (bitrate != null) s = s.copy(bitrate = bitrate)
                if (lossPct != null) s = s.copy(packetLossPct = lossPct)
                if (jitterMs != null) s = s.copy(jitterMs = jitterMs)
                if (rttMs != null) s = s.copy(rttMs = rttMs)
                s = when (encrypted) {
                    true -> s.copy(isEncrypted = true, encryptionType = "SRTP (AES-128)")
                    false -> s.copy(isEncrypted = false, encryptionType = "None")
                    null -> s.copy(isEncrypted = null, encryptionType = null)
                }
                s = s.copy(rating = rating, rtpStatus = "Active (Bidirectional RTP)")
                cur.copy(stats = s)
            }
        } catch (e: Throwable) {
            log("pollCallStatsOnce failed: ${e.message}", true)
        }
    }

    override fun onCallState(prm: OnCallStateParam) {
        SipEngine.registerCurrentThreadEx()
        val callIdEffective = effectiveCallId
        val ci = try { info } catch (e: Throwable) {
            log("onCallState: call $callIdEffective info retrieval failed: ${e.message}", true)
            return
        } ?: return

        val state = ci.state
        lastInviteStateName = state?.toString()
        if (state == pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED) {
            // Before any other disconnect work: queued incoming
            // setup/publish/service alert paths must see this call
            // as gone and must not ring for it.
            disconnectObserved = true
        }
        val statusCode = try { ci.lastStatusCode?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
        val statusText = ci.lastReason ?: ""

        log("onCallState: callId=$callIdEffective state=$state code=$statusCode reason=$statusText", false)

        when (state) {
            pjsip_inv_state.PJSIP_INV_STATE_CALLING -> {
                SipEngine.updateActiveCallSession {
                    it.copy(
                        state = CallState.DIALING,
                        stats = it.stats.copy(rtpStatus = "Calling...")
                    )
                }
            }
            pjsip_inv_state.PJSIP_INV_STATE_EARLY -> {
                SipEngine.updateActiveCallSession {
                    it.copy(
                        state = CallState.RINGING,
                        stats = it.stats.copy(rtpStatus = if (statusCode == 180) "180 Ringing" else "Early Media")
                    )
                }
            }
            pjsip_inv_state.PJSIP_INV_STATE_CONNECTING -> {
                SipEngine.updateActiveCallSession {
                    it.copy(state = CallState.DIALING)
                }
            }
            pjsip_inv_state.PJSIP_INV_STATE_CONFIRMED -> {
                startAudioWatchdog()
                startStatsPoll()
                // FIX (1.1.23, DialDuo 64434ec final form): make sure
                // the sound device is open and the bridge is built at
                // CONFIRMED — reopening ONLY missing devices, never
                // restarting a healthy stream.
                SipEngine.reopenAndBridgeCallAudio(callIdEffective, "CONFIRMED")
                val now = System.currentTimeMillis()
                SipEngine.updateActiveCallSession {
                    it.copy(
                        state = CallState.CONNECTED,
                        connectTimeMs = if (it.connectTimeMs > 0L) it.connectTimeMs else now,
                        // Rating stays as-is (UNAVAILABLE) until the first
                        // real RTCP sample arrives — never EXCELLENT by fiat.
                        stats = it.stats.copy(
                            rtpStatus = "200 OK (RTP Streaming)"
                        )
                    )
                }
            }
            pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED -> {
                stopAudioWatchdog()
                stopStatsPoll()
                val reasonMsg = CallHangupResolver.resolveDisconnectReason(statusCode, statusText)
                SipEngine.updateActiveCallSession {
                    it.copy(
                        state = CallState.DISCONNECTED,
                        stats = it.stats.copy(rtpStatus = reasonMsg, rating = CallQualityRating.UNAVAILABLE)
                    )
                }

                callMap.remove(callIdEffective)
                SipEngine.onCallDisconnectedInternal(callIdEffective, statusCode, reasonMsg)

                // Delayed native delete
                mainHandler.postDelayed({
                    SipEngine.runOnPjsipThread {
                        SipEngine.registerCurrentThreadEx()
                        synchronized(SipEngine.pjsipLock) {
                            try {
                                delete()
                                log("Native call $callIdEffective deleted safely", false)
                            } catch (e: Throwable) {
                                log("Error deleting call $callIdEffective: ${e.message}", true)
                            }
                        }
                    }
                }, 2000L)
            }
            else -> {}
        }
    }

    override fun onCallMediaState(prm: OnCallMediaStateParam) {
        val callIdEffective = effectiveCallId
        log("onCallMediaState: callId=$callIdEffective", false)
        SipEngine.registerCurrentThreadEx()
        synchronized(SipEngine.pjsipLock) {
            try {
                val ci = info ?: return
                val ep = SipEngine.endpoint ?: return
                val adm = ep.audDevManager() ?: return

                // Echo cancellation FIRST, before any bridge (FIX
                // 1.1.23). setEcOptions restarts the sound device and
                // tears down startTransmit bridges, so it must never run
                // after bridging (the old order restarted the device on
                // every call). applyEchoCancellation only calls
                // setEcOptions when the desired tail differs from the
                // device's actual tail — in the default state (software
                // EC off) it is a no-op and the device is not restarted
                // at all.
                SipEngine.applyEchoCancellation()

                // FIX (1.1.25, M-20): reconcile the session hold flag
                // from the real media state. A hold/unhold re-INVITE
                // the server rejects fires this with the truth
                // (ACTIVE vs LOCAL_HOLD); the optimistic tap flag must
                // not claim held/unheld against it.
                for (i in 0 until ci.media.size.toInt()) {
                    val mi = ci.media.get(i)
                    if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
                    val statusName = when (mi.status) {
                        pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE ->
                            "PJSUA_CALL_MEDIA_ACTIVE"
                        pjsua_call_media_status.PJSUA_CALL_MEDIA_LOCAL_HOLD ->
                            "PJSUA_CALL_MEDIA_LOCAL_HOLD"
                        pjsua_call_media_status.PJSUA_CALL_MEDIA_REMOTE_HOLD ->
                            "PJSUA_CALL_MEDIA_REMOTE_HOLD"
                        else -> null
                    }
                    val current = SipEngine.activeCall.value
                    if (current != null && current.callId.toIntOrNull() == callIdEffective) {
                        val reconciled = HoldReconcilePolicy.reconciledHold(
                            statusName, current.isOnHold
                        )
                        if (reconciled != null && reconciled != current.isOnHold) {
                            SipEngine.updateActiveCallSession {
                                it.copy(isOnHold = reconciled)
                            }
                            RecordingManager.refreshCaptureGate()
                        }
                    }
                    break
                }

                for (i in 0 until ci.media.size.toInt()) {
                    val mi = ci.media.get(i)
                    if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {

                        // FIX (1.1.23, DialDuo 9788df8): typecastFromMedia
                        // can return null (SWIG platform type); a null
                        // used to abort gains/recording/DTMF for this
                        // media. Skip just this stream instead.
                        val callAudio = AudioMedia.typecastFromMedia(getMedia(mi.index))
                            ?: continue

                        // Bidirectional audio bridge:
                        // 1. Microphone capture -> remote call
                        adm.captureDevMedia.startTransmit(callAudio)
                        // 2. Remote call -> speaker/earpiece playback
                        callAudio.startTransmit(adm.playbackDevMedia)

                        // Call-port gains (FIX 1.1.24, PJSUA2 docs):
                        // adjustRxLevel = mic -> remote (what the other
                        // side hears; 0 while muted so a mute tapped
                        // before media was ACTIVE, or an unhold
                        // re-INVITE while muted, stays muted);
                        // adjustTxLevel = remote -> us (listening
                        // volume, DialDuo parity: 4.2f -> 1.4x). The
                        // old mapping was swapped (mic really ran at
                        // 1.4x, listening at 1.15x) — see
                        // CallAudioLevelPolicy.
                        callAudio.adjustRxLevel(
                            CallAudioLevelPolicy.micToRemoteLevel(
                                SipEngine.activeCall.value?.isMuted == true,
                                SipAudioController.MIC_GAIN_REAL
                            )
                        )
                        callAudio.adjustTxLevel(
                            CallAudioLevelPolicy.remoteToUsLevel(
                                SipAudioController.callVolumeToPjsipLevel(SipAudioController.DEFAULT_RX_VOLUME)
                            )
                        )

                        // If the user already tapped Record, feed the
                        // live audio into the recorder now that the
                        // bridge exists. Without this the recorder sat
                        // on an empty file: startRecording creates it,
                        // but nothing ever transmitted into it.
                        if (RecordingManager.isRecordingActive()) {
                            RecordingManager.attachCallAudio(
                                callAudio,
                                adm.captureDevMedia
                            )
                        }

                        log("Audio media connected bidirectional for call $callIdEffective", false)
                    }
                }

                // Media is ACTIVE again — flush any DTMF digits keyed
                // while the path was down (e.g. during CALLING/EARLY).
                SipAudioController.flushPendingDtmf()

                // Update stats: encryption comes from the negotiated media
                // transport proto (RTP/SAVP = SRTP), NOT from remOfferer
                // (which only says who sent the SDP offer). Null means the
                // proto could not be determined — reported as "Unknown".
                var encrypted: Boolean? = null
                for (i in 0 until ci.media.size.toInt()) {
                    val mi = ci.media.get(i)
                    if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE
                    ) {
                        val si = try { getStreamInfo(mi.index) } catch (_: Throwable) { null }
                        encrypted = si?.proto?.swigValue()?.let { proto ->
                            when (proto) {
                                pjmedia_tp_proto.PJMEDIA_TP_PROTO_RTP_SAVP.swigValue() -> true
                                pjmedia_tp_proto.PJMEDIA_TP_PROTO_RTP_AVP.swigValue() -> false
                                else -> null
                            }
                        }
                        if (encrypted != null) break
                    }
                }
                SipEngine.updateActiveCallSession {
                    it.copy(
                        stats = when (encrypted) {
                            true -> it.stats.copy(
                                rtpStatus = "Active (Bidirectional RTP)",
                                isEncrypted = true,
                                encryptionType = "SRTP (AES-128)"
                            )
                            false -> it.stats.copy(
                                rtpStatus = "Active (Bidirectional RTP)",
                                isEncrypted = false,
                                encryptionType = "None"
                            )
                            null -> it.stats.copy(
                                rtpStatus = "Active (Bidirectional RTP)",
                                isEncrypted = null,
                                encryptionType = null
                            )
                        }
                    )
                }
                startStatsPoll()

            } catch (e: Throwable) {
                log("onCallMediaState failed for call $callIdEffective: ${e.message}", true)
            }
        }
    }

    override fun onCallTsxState(prm: OnCallTsxStateParam) {
        log("onCallTsxState: callId=$effectiveCallId", false)
    }

    /**
     * Log-only SDP diagnostics (FIX 1.1.23, DialDuo 11d33c1 hidden
     * bit): the c=/m= address lines of the local and remote SDP, so a
     * future one-way-audio / NAT diagnosis has real data instead of
     * guesses. Zero behaviour change.
     */
    override fun onCallSdpCreated(prm: OnCallSdpCreatedParam) {
        try {
            SipEngine.registerCurrentThreadEx()
            val local = summarizeSdpAddressLines(prm.sdp?.wholeSdp)
            val remote = summarizeSdpAddressLines(prm.remSdp?.wholeSdp)
            log("onCallSdpCreated: callId=$effectiveCallId local=[$local] remote=[$remote]", false)
        } catch (e: Throwable) {
            log("onCallSdpCreated log failed: ${e.message}", true)
        }
    }

    private fun summarizeSdpAddressLines(wholeSdp: String?): String {
        if (wholeSdp.isNullOrBlank()) return "none"
        return wholeSdp.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("c=") || it.startsWith("m=") }
            .joinToString(" | ")
            .ifBlank { "none" }
    }
}
