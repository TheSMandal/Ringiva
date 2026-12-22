package app.netlify.ringiva.sip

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
     *  re-INVITE unhold), flushed by [flushPendingDtmf] once the audio path is up. */
    private val pendingDtmfChars = java.util.Collections.synchronizedList(mutableListOf<Char>())

    /**
     * Maps the app's 0..6 volume-bar scale to PJSIP's conference-bridge level,
     * where 1.0 = no adjustment, 0 = muted, 2.0 = amplified two times. Feeding
     * the raw 0..6 factor into the bridge would over-amp/clip outgoing audio.
     */
    fun callVolumeToPjsipLevel(factor: Float): Float = (factor / 3f).coerceIn(0f, 2f)

    /** Listening (RX) volume for the active call, via the conference bridge. */
    fun setCallVolume(factor: Float) {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            val level = callVolumeToPjsipLevel(factor)
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    try {
                        val ci = call.info
                        for (i in 0 until ci.media.size.toInt()) {
                            val mi = ci.media.get(i)
                            if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                                mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                                // FIX (1.1.23, DialDuo 9788df8): typecastFromMedia
                                // is a SWIG platform type and can return null;
                                // a null here used to abort the whole block.
                                val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                                // Call-port directions (FIX 1.1.24, PJSUA2
                                // docs): adjustTxLevel = remote voice into
                                // the bridge = what we hear (listening);
                                // adjustRxLevel = mic to remote. The old
                                // mapping was swapped — see
                                // CallAudioLevelPolicy.
                                aud?.adjustTxLevel(CallAudioLevelPolicy.remoteToUsLevel(level))
                            }
                        }
                        SipLogger.log(TAG, "Call volume (listening) set to factor $factor (bridge level $level)")
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "setCallVolume failed: ${e.message}", true)
                    }
                }
            }
        }
    }

    fun setMute(muted: Boolean) {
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
                                // Null-safe typecast (see setCallVolume).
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
            // FIX (1.1.23, DialDuo 64434ec): no endpoint, no DTMF; and
            // the send runs under pjsipLock so it cannot race a media
            // bridge rebuild (onCallMediaState / reconnect).
            if (SipEngine.endpoint == null) return@runOnPjsipThread
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    synchronized(SipEngine.pjsipLock) {
                        // Per-digit delivery with fallback + buffering: a digit
                        // pressed before the media is ACTIVE used to be lost
                        // (dialDtmf threw and the digit was dropped). Now a
                        // failed digit is buffered and flushed once the audio
                        // path is up (see flushPendingDtmf).
                        for (digit in digits) {
                            if (!trySendDtmf(call, digit)) {
                                pendingDtmfChars.add(digit)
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
            // Endpoint guard + pjsipLock, same as dialDtmf (FIX 1.1.23).
            // Callers inside pjsipLock post here asynchronously, and
            // synchronized is re-entrant, so this cannot deadlock.
            if (SipEngine.endpoint == null) return@runOnPjsipThread
            SipEngine.activeCall.value?.let { session ->
                SipEngine.callMap[session.callId.toIntOrNull() ?: return@let]?.let { call ->
                    synchronized(SipEngine.pjsipLock) {
                        if (!isCallMediaActive(call)) return@let
                        if (pendingDtmfChars.isEmpty()) return@let
                        // synchronizedList requires manual synchronisation
                        // during iteration (fail-fast iterator).
                        synchronized(pendingDtmfChars) {
                            SipLogger.log(TAG, "flushPendingDtmf: sending buffered digits ${pendingDtmfChars.joinToString("")}", false)
                            val iterator = pendingDtmfChars.iterator()
                            while (iterator.hasNext()) {
                                val d = iterator.next()
                                if (trySendDtmf(call, d)) iterator.remove()
                            }
                        }
                    }
                }
            }
        }
    }

    /** Drops any buffered DTMF digits (call ended / new call about to start). */
    fun clearPendingDtmf() {
        pendingDtmfChars.clear()
    }

    fun setHold(hold: Boolean) {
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
                            // pjsua does not always re-fire onCallMediaState
                            // after the re-INVITE completes — re-establish
                            // the audio bridge so the call does not go
                            // silent after un-hold (DialDuo parity; final
                            // reopen form, FIX 1.1.23).
                            SipEngine.reopenAndBridgeCallAudio(callIdInt, "unhold")
                        }
                        SipEngine.updateActiveCallSession { it.copy(isOnHold = hold) }
                        SipLogger.log(TAG, "Hold set to $hold for call $callIdInt")
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "setHold failed: ${e.message}", true)
                        // Revert the optimistic update, same as setMute.
                        SipEngine.updateActiveCallSession { it.copy(isOnHold = !hold) }
                    }
                }
            }
        }
    }
}
