package com.example.sip

import android.util.Log
import org.pjsip.pjsua2.*

object SipAudioController {
    private const val TAG = "SipAudioController"
    const val MIC_GAIN_REAL = 1.2f
    const val MIC_GAIN_EMULATOR = 2.5f
    const val DEFAULT_RX_VOLUME = 6.0f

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
                                val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                                if (muted) {
                                    aud.adjustTxLevel(0f)
                                } else {
                                    aud.adjustTxLevel(MIC_GAIN_REAL)
                                }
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
            SipEngine.activeCall.value?.let { session ->
                val callIdInt = session.callId.toIntOrNull() ?: return@let
                SipEngine.callMap[callIdInt]?.let { call ->
                    try {
                        // Send RFC 2833 telephone-event
                        call.dialDtmf(digits)
                        SipLogger.log(TAG, "Dialed DTMF '$digits' on call $callIdInt")
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "dialDtmf failed: ${e.message}", true)
                    }
                }
            }
        }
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
