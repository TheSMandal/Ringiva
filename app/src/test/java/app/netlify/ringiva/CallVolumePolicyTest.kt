package app.netlify.ringiva

import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import app.netlify.ringiva.audio.AudioDeviceRoute
import app.netlify.ringiva.sip.CallState
import app.netlify.ringiva.sip.CallVolumePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallVolumePolicyTest {

    @Test
    fun noCallUsesMusicStream() {
        assertEquals(
            AudioManager.STREAM_MUSIC,
            CallVolumePolicy.resolveVolumeControlStream(
                state = null,
                isIncoming = false,
                route = AudioDeviceRoute.EARPIECE,
                isBluetoothScoOn = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            )
        )
        assertEquals(
            AudioManager.STREAM_MUSIC,
            CallVolumePolicy.resolveVolumeControlStream(
                state = CallState.DISCONNECTED,
                isIncoming = true,
                route = AudioDeviceRoute.EARPIECE,
                isBluetoothScoOn = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            )
        )
    }

    @Test
    fun incomingRingingUsesRingStream() {
        assertEquals(
            AudioManager.STREAM_RING,
            CallVolumePolicy.resolveVolumeControlStream(
                state = CallState.INCOMING,
                isIncoming = true,
                route = AudioDeviceRoute.EARPIECE,
                isBluetoothScoOn = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            )
        )
    }

    @Test
    fun connectedCallUsesVoiceCallStream() {
        assertEquals(
            AudioManager.STREAM_VOICE_CALL,
            CallVolumePolicy.resolveVolumeControlStream(
                state = CallState.CONNECTED,
                isIncoming = false,
                route = AudioDeviceRoute.SPEAKERPHONE,
                isBluetoothScoOn = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            )
        )
    }

    @Test
    fun bluetoothBeforeAndroid12UsesDefaultStream() {
        assertEquals(
            AudioManager.USE_DEFAULT_STREAM_TYPE,
            CallVolumePolicy.resolveVolumeControlStream(
                state = CallState.CONNECTED,
                isIncoming = false,
                route = AudioDeviceRoute.BLUETOOTH,
                isBluetoothScoOn = false,
                sdkInt = Build.VERSION_CODES.R
            )
        )
        assertEquals(
            AudioManager.USE_DEFAULT_STREAM_TYPE,
            CallVolumePolicy.resolveVolumeControlStream(
                state = CallState.CONNECTED,
                isIncoming = false,
                route = AudioDeviceRoute.EARPIECE,
                isBluetoothScoOn = true,
                sdkInt = Build.VERSION_CODES.R
            )
        )
    }

    @Test
    fun bluetoothFromAndroid12UsesVoiceCallStream() {
        assertEquals(
            AudioManager.STREAM_VOICE_CALL,
            CallVolumePolicy.resolveVolumeControlStream(
                state = CallState.CONNECTED,
                isIncoming = false,
                route = AudioDeviceRoute.BLUETOOTH,
                isBluetoothScoOn = true,
                sdkInt = Build.VERSION_CODES.S
            )
        )
    }

    @Test
    fun volumeKeysAreRecognised() {
        assertTrue(CallVolumePolicy.isVolumeKey(KeyEvent.KEYCODE_VOLUME_UP))
        assertTrue(CallVolumePolicy.isVolumeKey(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertFalse(CallVolumePolicy.isVolumeKey(KeyEvent.KEYCODE_POWER))
    }

    @Test
    fun volumeKeySilencesOnlyIncomingRinging() {
        assertTrue(
            CallVolumePolicy.shouldSilenceRingerOnVolumeKey(
                KeyEvent.KEYCODE_VOLUME_DOWN,
                CallState.INCOMING,
                isIncoming = true
            )
        )
        assertFalse(
            CallVolumePolicy.shouldSilenceRingerOnVolumeKey(
                KeyEvent.KEYCODE_VOLUME_DOWN,
                CallState.CONNECTED,
                isIncoming = true
            )
        )
        assertFalse(
            CallVolumePolicy.shouldSilenceRingerOnVolumeKey(
                KeyEvent.KEYCODE_VOLUME_DOWN,
                CallState.INCOMING,
                isIncoming = false
            )
        )
        assertFalse(
            CallVolumePolicy.shouldSilenceRingerOnVolumeKey(
                KeyEvent.KEYCODE_POWER,
                CallState.INCOMING,
                isIncoming = true
            )
        )
    }
}
