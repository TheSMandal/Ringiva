package com.example.sip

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

    @Volatile
    private var isDeleted = false

    val effectiveCallId: Int
        get() {
            if (isDeleted) return callId
            return try {
                val realId = id
                if (realId >= 0) realId else callId
            } catch (_: Throwable) {
                callMap.entries.firstOrNull { it.value === this }?.key ?: callId
            }
        }

    override fun delete() {
        if (isDeleted) return
        isDeleted = true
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

    override fun onCallState(prm: OnCallStateParam) {
        SipEngine.registerCurrentThreadEx()
        val callIdEffective = effectiveCallId
        val ci = try { info } catch (e: Throwable) {
            log("onCallState: call $callIdEffective info retrieval failed: ${e.message}", true)
            return
        } ?: return

        val state = ci.state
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
                val now = System.currentTimeMillis()
                SipEngine.updateActiveCallSession {
                    it.copy(
                        state = CallState.CONNECTED,
                        connectTimeMs = if (it.connectTimeMs > 0L) it.connectTimeMs else now,
                        stats = it.stats.copy(
                            rtpStatus = "200 OK (RTP Streaming)",
                            rating = CallQualityRating.EXCELLENT
                        )
                    )
                }
            }
            pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED -> {
                stopAudioWatchdog()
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

                for (i in 0 until ci.media.size.toInt()) {
                    val mi = ci.media.get(i)
                    if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {

                        val callAudio = AudioMedia.typecastFromMedia(getMedia(mi.index))

                        // Bidirectional audio bridge:
                        // 1. Microphone capture -> remote call
                        adm.captureDevMedia.startTransmit(callAudio)
                        // 2. Remote call -> speaker/earpiece playback
                        callAudio.startTransmit(adm.playbackDevMedia)

                        // Apply software/hardware gain
                        callAudio.adjustTxLevel(SipAudioController.MIC_GAIN_REAL)

                        log("Audio media connected bidirectional for call $callIdEffective", false)
                    }
                }

                // Update stats
                SipEngine.updateActiveCallSession {
                    it.copy(
                        stats = it.stats.copy(
                            rtpStatus = "Active (Bidirectional RTP)",
                            isEncrypted = ci.remOfferer ?: false
                        )
                    )
                }

            } catch (e: Throwable) {
                log("onCallMediaState failed for call $callIdEffective: ${e.message}", true)
            }
        }
    }

    override fun onCallTsxState(prm: OnCallTsxStateParam) {
        log("onCallTsxState: callId=$effectiveCallId", false)
    }
}
