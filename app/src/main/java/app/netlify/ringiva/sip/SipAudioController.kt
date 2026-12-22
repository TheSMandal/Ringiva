package app.netlify.ringiva.sip

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.pjsip.pjsua2.*

object SipAudioController {
    private const val TAG = "SipAudioController"
    // TX (mic) bridge gain. DialDuo parity 1.15 (FIX 1.1.23; was 1.2,
    // which stacked with the HAL AGC on the TX path).
    const val MIC_GAIN_REAL = 1.15f
    const val MIC_GAIN_EMULATOR = 2.5f
    /**
     * Fixed default PJSIP RX bridge gain applied at call start. Set to 4.2f (maps to
     * 1.4x via [callVolumeToPjsipLevel]) for crisp, clear speech without digital peak
     * clipping on wideband G.722 or loud voices, while native STREAM_VOICE_CALL volume
     * controls full output loudness via the hardware rocker. (Was 6.0f — declared but
     * never used; fed raw into the bridge it would map to 2.0x = clipping.
     * DialDuo parity: 4.2f.)
     */
    const val DEFAULT_RX_VOLUME = 4.2f

    /** DTMF digits keyed while the call media was not yet ACTIVE (CALLING/EARLY or
     *  re-INVITE unhold), flushed by [flushPendingDtmf] once the audio path is up.
     *  FIX (1.1.25, M-21): tagged by callId (see DtmfBuffer) so digits
     *  can never leak into the next call. */
    private val pendingDtmf = DtmfBuffer()

    /**
     * Maps the app's 0..6 volume-bar scale to PJSIP's conference-bridge level,
     * where 1.0 = no adjustment, 0 = muted, 2.0 = amplified two times. Feeding
     * the raw 0..6 factor into the bridge would over-amp/clip outgoing audio.
     */
    fun callVolumeToPjsipLevel(factor: Float): Float = (factor / 3f).coerceIn(0f, 2f)

    // FIX (1.1.25, m-09): setCallVolume deleted — zero callers in the
    // whole tree (grep-verified); the hardware rocker on
    // STREAM_VOICE_CALL is the listening-volume path, and the bridge
    // listening level is the fixed DEFAULT_RX_VOLUME applied at
    // media activation. Dead code claiming a user volume control
    // that nothing could reach.

    fun setMute(muted: Boolean) {
        // Absolute set (R-02/M-19): the session flag is the truth
        // even before media is ACTIVE — onCallMediaState applies the
        // level from it at activation, so a mute tapped while ringing
        // (or from the system/BT UI) is honoured, never lost.
        SipEngine.updateActiveCallSession { it.copy(isMuted = muted) }
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    try {
                        val ci = call.info
                        for (i in 0 until ci.media.size.toInt()) {
                            val mi = ci.media.get(i)
                            if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                                mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                                // Null-safe typecast (SWIG platform type).
                                val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                                // Mute silences mic -> remote ONLY (FIX
                                // 1.1.24): on the call port that direction
                                // is adjustRxLevel (bridge -> call port).
                                // The old adjustTxLevel(0f) muted what
                                // Samim heard and left his mic open.
                                // Listening level is never touched here.
                                aud?.adjustRxLevel(
                                    CallAudioLevelPolicy.micToRemoteLevel(muted, MIC_GAIN_REAL)
                                )
                            }
                        }
                        SipEngine.updateActiveCallSession { it.copy(isMuted = muted) }
                        // R-03: muted speech must stop feeding the
                        // recorder in the same moment.
                        RecordingManager.refreshCaptureGate()
                        SipLogger.log(TAG, "Mute set to $muted for call $callIdInt")
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "setMute failed: ${e.message}", true)
                        // The button already showed the new state
                        // (optimistic update in SipEngine.toggleMute) —
                        // put it back so the UI never claims a mute
                        // that did not happen.
                        SipEngine.updateActiveCallSession { it.copy(isMuted = !muted) }
                    }
                }
            }
        }
    }

    fun dialDtmf(digits: String) {
        if (digits.isBlank()) return
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            if (SipEngine.endpoint == null) return@runOnPjsipThread
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    synchronized(SipEngine.pjsipLock) {
                        // FIX (1.1.25, M-21): validate every digit,
                        // and BUFFER while the media is not ACTIVE —
                        // the old code fell back to SIP INFO into an
                        // early dialog on any dialDtmf failure, the
                        // exact retransmission trap its own comment
                        // warns about. INFO is now only the fallback
                        // when media is ACTIVE but telephone-event is
                        // unavailable (see trySendDtmf).
                        val mediaActive = isCallMediaActive(call)
                        for (digit in digits) {
                            if (!DtmfPolicy.isValidDigit(digit)) {
                                SipLogger.log(TAG, "dialDtmf: ignoring invalid digit '$digit'", true)
                                continue
                            }
                            if (!mediaActive) {
                                pendingDtmf.offer(callIdInt, digit)
                                SipLogger.log(TAG, "dialDtmf: buffering '$digit' until media is ACTIVE", false)
                            } else if (!trySendDtmf(call, digit)) {
                                pendingDtmf.offer(callIdInt, digit)
                                SipLogger.log(TAG, "dialDtmf: buffering '$digit' (send failed, will retry)", false)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Delivers a single digit automatically: RFC 4733/2833 telephone-event RTP
     * (PJSIP `dialDtmf`) by default, falling back to an in-dialog SIP INFO request
     * (`application/dtmf-relay` body, `Signal=<digit>`) when the telephone-event
     * channel is unavailable. Returns true when the digit was accepted for sending.
     * DialDuo parity — with its warning: INFO is fallback-only, never first
     * (one gateway retransmitted INFO forever and the call died with 408).
     */
    private fun trySendDtmf(call: Call, digit: Char): Boolean {
        return try {
            call.dialDtmf(digit.toString())
            true
        } catch (fallbackCause: Throwable) {
            SipLogger.log(TAG, "dialDtmf: RFC2833 unavailable (${fallbackCause.message}) — switching to SIP INFO for '$digit'", true)
            try {
                sendSipInfoDtmf(call, digit)
                true
            } catch (e: Throwable) {
                SipLogger.log(TAG, "dialDtmf failed for '$digit': ${e.message} (buffering for retry)", true)
                false
            }
        }
    }

    /**
     * Sends a single digit as an in-dialog SIP INFO request using the classic
     * `application/dtmf-relay` body (`Signal=<digit>`). Widely understood by
     * call-through/PBX gateways (Asterisk, most VAS platforms) that do not
     * interpret RFC 2833 telephone-event RTP.
     */
    private fun sendSipInfoDtmf(call: Call, digit: Char) {
        val prm = CallSendRequestParam().apply { method = "INFO" }
        prm.txOption = SipTxOption().apply {
            contentType = "application/dtmf-relay"
            msgBody = "Signal=$digit\r\nDuration=160"
        }
        call.sendRequest(prm)
    }

    /** Whether the call's audio stream is ACTIVE and can carry DTMF (RFC2833). */
    private fun isCallMediaActive(call: Call): Boolean {
        return try {
            val ci = call.info
            for (i in 0 until ci.media.size.toInt()) {
                val mi = ci.media.get(i)
                if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                    return true
                }
            }
            false
        } catch (e: Throwable) {
            SipLogger.log(TAG, "isCallMediaActive failed: ${e.message}", true)
            false
        }
    }

    /**
     * Sends any DTMF digits that were buffered while the call media was not yet
     * ACTIVE (e.g. digits keyed during the CALLING/EARLY phase). Safe to call
     * whenever the audio path is (re)established; it is a no-op when there is no
     * active media or nothing is buffered.
     *
     * Digits are removed from the buffer one-at-a-time ONLY after PJSIP reports a
     * successful send. If a digit fails, the remaining (and failed) digits stay
     * buffered so the next flush retries them instead of losing the key press.
     */
    fun flushPendingDtmf() {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            if (SipEngine.endpoint == null) return@runOnPjsipThread
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    synchronized(SipEngine.pjsipLock) {
                        if (!isCallMediaActive(call)) return@let
                        // Only this call's digits, in keyed order;
                        // stop at the first failure so the rest stay
                        // buffered for the next flush (M-21).
                        for (digit in pendingDtmf.snapshot(callIdInt)) {
                            if (trySendDtmf(call, digit)) {
                                pendingDtmf.removeFirst(callIdInt, digit)
                            } else {
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    /** Drops buffered DTMF digits: [callId]'s when given (that call
     *  ended), otherwise all (a new call is about to start). M-21. */
    fun clearPendingDtmf(callId: Int? = null) {
        pendingDtmf.clear(callId)
    }

    /**
     * Absolute hold set (FIX 1.1.25, M-20): [hold] is the desired
     * state, never a toggle, so Telecom onHold/onUnhold and the
     * in-app button can never invert each other. The session flag is
     * optimistic; the real media state reconciles it
     * (onCallMediaState + the delayed check below), so a re-INVITE
     * the server rejects returns the UI to the truth instead of
     * claiming held forever. Unhold no longer rebuilds the bridge
     * before the re-INVITE completes — onCallMediaState bridges when
     * media is ACTIVE again, and the delayed reconcile rebuilds only
     * if pjsua did not re-fire it.
     */
    fun setHold(hold: Boolean) {
        SipEngine.updateActiveCallSession { it.copy(isOnHold = hold) }
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    try {
                        val prm = CallOpParam(true)
                        if (hold) {
                            call.setHold(prm)
                        } else {
                            prm.opt.flag = pjsua_call_flag.PJSUA_CALL_UNHOLD.swigValue().toLong()
                            call.reinvite(prm)
                        }
                        SipEngine.updateActiveCallSession { it.copy(isOnHold = hold) }
                        // R-03: held speech must not feed the recorder.
                        RecordingManager.refreshCaptureGate()
                        SipLogger.log(TAG, "Hold set to $hold for call $callIdInt")
                        scheduleHoldReconcile(callIdInt, hold)
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "setHold failed: ${e.message}", true)
                        // Revert the optimistic update, same as setMute.
                        SipEngine.updateActiveCallSession { it.copy(isOnHold = !hold) }
                        RecordingManager.refreshCaptureGate()
                    }
                }
            }
        }
    }

    /**
     * Delayed truth check after a hold/unhold re-INVITE: read the
     * real media status and reconcile the session flag. On a
     * confirmed unhold with ACTIVE media, rebuild the bridge (covers
     * pjsua not re-firing onCallMediaState) — after completion, not
     * before it.
     */
    private fun scheduleHoldReconcile(callIdInt: Int, desiredHold: Boolean) {
        Handler(Looper.getMainLooper()).postDelayed({
            SipEngine.runOnPjsipThread {
                SipEngine.registerCurrentThreadEx()
                val session = SipEngine.activeCall.value ?: return@runOnPjsipThread
                if (session.callId.toIntOrNull() != callIdInt) return@runOnPjsipThread
                val call = SipEngine.callMap[callIdInt] ?: return@runOnPjsipThread
                val statusName = try {
                    val ci = call.info
                    var name: String? = null
                    for (i in 0 until ci.media.size.toInt()) {
                        val mi = ci.media.get(i)
                        if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO) {
                            name = when (mi.status) {
                                pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE ->
                                    "PJSUA_CALL_MEDIA_ACTIVE"
                                pjsua_call_media_status.PJSUA_CALL_MEDIA_LOCAL_HOLD ->
                                    "PJSUA_CALL_MEDIA_LOCAL_HOLD"
                                pjsua_call_media_status.PJSUA_CALL_MEDIA_REMOTE_HOLD ->
                                    "PJSUA_CALL_MEDIA_REMOTE_HOLD"
                                else -> null
                            }
                            break
                        }
                    }
                    name
                } catch (_: Throwable) {
                    null
                }
                val reconciled = HoldReconcilePolicy.reconciledHold(statusName, session.isOnHold)
                if (reconciled != null && reconciled != session.isOnHold) {
                    SipLogger.log(
                        TAG,
                        "Hold reconciled from media state: desired=$desiredHold " +
                            "media=$statusName -> isOnHold=$reconciled",
                        true
                    )
                    SipEngine.updateActiveCallSession { it.copy(isOnHold = reconciled) }
                    RecordingManager.refreshCaptureGate()
                }
                if (!desiredHold && statusName == "PJSUA_CALL_MEDIA_ACTIVE") {
                    SipEngine.reopenAndBridgeCallAudio(callIdInt, "unhold-reconcile")
                }
            }
        }, 1500L)
    }
}
