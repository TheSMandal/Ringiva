package app.netlify.ringiva.sip

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.netlify.ringiva.audio.AudioDeviceRoute
import app.netlify.ringiva.audio.AudioRoutingPolicy

class SipAudioRouter(
    private val context: Context,
    private val audioManager: AudioManager
) {
    private val TAG = "SipAudioRouter"
    private var audioFocusRequest: AudioFocusRequest? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isBluetoothConnected(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                devices.any { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoAvailableOffCall
            }
        } catch (e: Throwable) {
            Log.w(TAG, "isBluetoothConnected failed: ${e.message}")
            false
        }
    }

    fun routeAudioToDefault() {
        // FIX (1.1.23, DialDuo 9a6e550 + 033b5da): honour the route the
        // user explicitly chose (preferredAudioRoute, set from
        // AudioRouteManager.setRoute) — an earpiece choice is no longer
        // overridden by auto-Bluetooth when the call connects, and a
        // failed Bluetooth route falls back to earpiece instead of
        // leaving session flags claiming Bluetooth. Router calls are
        // try/catch-hardened (DialDuo d1d539e): AudioManager can throw
        // SecurityException / dead-object on some OEMs, and that must
        // never propagate into call setup.
        // FIX (1.1.25, M-19): the decision itself is AudioRoutingPolicy
        // (single authority, JVM-tested); this only executes it.
        try {
            requestAudioFocus()
            val session = SipEngine.activeCall.value
            val speakerOn = audioManager.isSpeakerphoneOn || session?.isSpeakerOn == true
            when (AudioRoutingPolicy.defaultRoute(
                preferred = SipEngine.preferredAudioRoute,
                speakerOn = speakerOn,
                bluetoothCallCapable = isBluetoothConnected()
            )) {
                AudioDeviceRoute.SPEAKERPHONE -> routeAudioToSpeaker(true)
                AudioDeviceRoute.BLUETOOTH ->
                    if (!routeAudioToBluetooth()) routeAudioToEarpiece()
                AudioDeviceRoute.EARPIECE -> routeAudioToEarpiece()
                AudioDeviceRoute.WIRED_HEADSET, null -> Unit // do not reroute
            }
        } catch (e: Throwable) {
            Log.w(TAG, "routeAudioToDefault failed: ${e.message}")
        }
    }

    /**
     * FIX (1.1.25, M-19): routing must never force-unmute. The old
     * code set isMicrophoneMute=false on every route change, which
     * would have inverted a system/Bluetooth mute (R-02) the moment
     * the route moved. The system mic state now mirrors the session
     * mute flag instead.
     */
    private fun mirrorSystemMicMute() {
        try {
            audioManager.isMicrophoneMute =
                SipEngine.activeCall.value?.isMuted == true
        } catch (_: Throwable) {}
    }

    /** Routes to earpiece; returns the real setCommunicationDevice
     *  result (true pre-Android-12). Session flags update only on
     *  success (FIX 1.1.23, DialDuo 033b5da). */
    fun routeAudioToEarpiece(): Boolean {
        return try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            mirrorSystemMicMute()
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false

            var ok = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val earpieceDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                ok = if (earpieceDevice != null) {
                    audioManager.setCommunicationDevice(earpieceDevice)
                } else {
                    audioManager.clearCommunicationDevice()
                    true
                }
            }
            if (ok) {
                SipEngine.updateActiveCallSession { it.copy(isSpeakerOn = false, isBluetoothOn = false) }
            }
            ok
        } catch (e: Throwable) {
            Log.w(TAG, "routeAudioToEarpiece failed: ${e.message}")
            false
        }
    }

    /** Routes to loudspeaker (or earpiece when [on] is false); returns
     *  the real routing result. Session flags update only on success. */
    fun routeAudioToSpeaker(on: Boolean): Boolean {
        return try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            mirrorSystemMicMute()
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = on

            var ok = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (on) {
                    val devices = audioManager.availableCommunicationDevices
                    val speakerDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (speakerDevice != null) {
                        ok = audioManager.setCommunicationDevice(speakerDevice)
                    }
                } else {
                    return routeAudioToEarpiece()
                }
            }
            if (ok) {
                SipEngine.updateActiveCallSession { it.copy(isSpeakerOn = on, isBluetoothOn = false) }
            }
            ok
        } catch (e: Throwable) {
            Log.w(TAG, "routeAudioToSpeaker failed: ${e.message}")
            false
        }
    }

    /** Routes to Bluetooth; false when no Bluetooth device exists or
     *  the OS refuses the route (caller falls back to earpiece).
     *  Session flags update only on success. */
    fun routeAudioToBluetooth(): Boolean {
        return try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            mirrorSystemMicMute()
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false

            val ok: Boolean
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val btDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ok = btDevice != null && audioManager.setCommunicationDevice(btDevice)
            } else {
                @Suppress("DEPRECATION")
                audioManager.startBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = true
                ok = true
            }
            if (ok) {
                SipEngine.updateActiveCallSession { it.copy(isSpeakerOn = false, isBluetoothOn = true) }
            }
            ok
        } catch (e: Throwable) {
            Log.w(TAG, "routeAudioToBluetooth failed: ${e.message}")
            false
        }
    }

    /**
     * FIX (1.1.25, m-11): focus changes were only logged, so a
     * competing call/app fought the SIP audio. Safest standard
     * choice (recorded): permanent/transient focus loss puts the
     * SIP call on hold (AudioFocusPolicy); duck is ignored; regaining
     * focus never auto-unholds — the user resumes explicitly, so
     * audio never restarts by surprise.
     */
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        Log.d(TAG, "Audio focus changed: $focusChange")
        val session = SipEngine.activeCall.value
        val action = AudioFocusPolicy.decide(
            focusChange = focusChange,
            hasActiveCall = session != null &&
                session.state == CallState.CONNECTED,
            isOnHold = session?.isOnHold == true
        )
        if (action == AudioFocusAction.HOLD_CALL) {
            Log.w(TAG, "Audio focus lost ($focusChange): holding SIP call")
            SipEngine.setHoldAbsolute(true)
        }
    }

    fun requestAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest == null) {
                    val attributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                        .setAudioAttributes(attributes)
                        .setAcceptsDelayedFocusGain(true)
                        .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                        .build()
                }
                audioFocusRequest?.let {
                    val result = audioManager.requestAudioFocus(it)
                    if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        Log.w(TAG, "requestAudioFocus not granted: $result")
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                )
            }
        } catch (e: Throwable) {
            Log.w(TAG, "requestAudioFocus failed: ${e.message}")
        }
    }

    /**
     * Resets AudioManager to normal after a call (FIX 1.1.23, DialDuo
     * 9a6e550): the reset is DELAYED (500 ms, 2000 ms for 486/487 busy
     * so the busy tone is not cut off) and only runs if no new call
     * started inside the window — an immediate reset used to tear
     * down a successor call's audio mode. The preferred route is
     * cleared immediately; only the AudioManager reset is delayed.
     */
    fun restoreAudio(statusCode: Int = 0) {
        SipEngine.setPreferredAudioRoute(null)
        val delayMs = if (statusCode == 486 || statusCode == 487) 2000L else 500L
        mainHandler.postDelayed({
            if (SipEngine.activeCall.value != null || SipEngine.incomingCall.value != null) {
                Log.d(TAG, "restoreAudio skipped: a new call is live")
                return@postDelayed
            }
            resetAudioManagerNow()
        }, delayMs)
    }

    private fun resetAudioManagerNow() {
        try {
            audioManager.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
            try {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
            } catch (_: Exception) {}

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(focusChangeListener)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "restoreAudio failed: ${e.message}")
        }
    }
}
