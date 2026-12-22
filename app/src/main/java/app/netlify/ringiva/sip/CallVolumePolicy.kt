package app.netlify.ringiva.sip

import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import app.netlify.ringiva.audio.AudioDeviceRoute

/**
 * Pure call-volume policy (FIX 1.1.23, DialDuo 9a6e550 + 0eae460,
 * re-typed to Ringiva's CallState/AudioDeviceRoute). Ringiva had no
 * volumeControlStream and no volume-key handling at all: the rocker
 * followed the Android default instead of ring/voice-call by state,
 * and pressing volume while ringing adjusted a stream instead of
 * silencing the ringer like a normal phone.
 */
object CallVolumePolicy {

    fun isCallSessionLive(state: CallState?): Boolean =
        state != null && state != CallState.IDLE && state != CallState.DISCONNECTED

    fun isIncomingRinging(state: CallState?, isIncoming: Boolean): Boolean =
        isIncoming && state == CallState.INCOMING

    /**
     * Which stream the hardware volume rocker adjusts:
     * - no live call → music (normal app behaviour)
     * - incoming ringing → ring stream
     * - Bluetooth before Android 12 → default stream (SCO volume is
     *   not on STREAM_VOICE_CALL there)
     * - otherwise → voice-call stream
     */
    fun resolveVolumeControlStream(
        state: CallState?,
        isIncoming: Boolean,
        route: AudioDeviceRoute,
        isBluetoothScoOn: Boolean,
        sdkInt: Int
    ): Int = when {
        !isCallSessionLive(state) -> AudioManager.STREAM_MUSIC
        isIncomingRinging(state, isIncoming) -> AudioManager.STREAM_RING
        (route == AudioDeviceRoute.BLUETOOTH || isBluetoothScoOn) &&
            sdkInt < Build.VERSION_CODES.S -> AudioManager.USE_DEFAULT_STREAM_TYPE
        else -> AudioManager.STREAM_VOICE_CALL
    }

    fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    /** Volume key while an incoming call rings = silence the ringer
     *  (standard phone behaviour), never reject the call. */
    fun shouldSilenceRingerOnVolumeKey(
        keyCode: Int,
        state: CallState?,
        isIncoming: Boolean
    ): Boolean = isVolumeKey(keyCode) && isIncomingRinging(state, isIncoming)
}
