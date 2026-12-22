package app.netlify.ringiva

import app.netlify.ringiva.audio.AudioDeviceRoute
import app.netlify.ringiva.audio.AudioRoutingPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.25): routing decisions (M-19) and proximity route rule
 * (m-07). The achieved route on a real device is phone-proven only.
 */
class AudioRoutingPolicyTest {

    @Test
    fun explicitEarpiecePreferenceBeatsAutoBluetooth() {
        assertEquals(
            AudioDeviceRoute.EARPIECE,
            AudioRoutingPolicy.defaultRoute(
                preferred = AudioDeviceRoute.EARPIECE,
                speakerOn = false,
                bluetoothCallCapable = true
            )
        )
    }

    @Test
    fun defaultRouteWithoutPreference() {
        assertEquals(
            AudioDeviceRoute.SPEAKERPHONE,
            AudioRoutingPolicy.defaultRoute(null, speakerOn = true, bluetoothCallCapable = true)
        )
        assertEquals(
            AudioDeviceRoute.BLUETOOTH,
            AudioRoutingPolicy.defaultRoute(null, speakerOn = false, bluetoothCallCapable = true)
        )
        assertEquals(
            AudioDeviceRoute.EARPIECE,
            AudioRoutingPolicy.defaultRoute(null, speakerOn = false, bluetoothCallCapable = false)
        )
        // Wired headset: do not reroute.
        assertNull(
            AudioRoutingPolicy.defaultRoute(
                AudioDeviceRoute.WIRED_HEADSET, speakerOn = false, bluetoothCallCapable = true
            )
        )
    }

    @Test
    fun a2dpOnlyIsNotCallBluetooth() {
        assertFalse(AudioRoutingPolicy.bluetoothCallCapable(hasSco = false, hasBleHeadset = false))
        assertTrue(AudioRoutingPolicy.bluetoothCallCapable(hasSco = true, hasBleHeadset = false))
        assertTrue(AudioRoutingPolicy.bluetoothCallCapable(hasSco = false, hasBleHeadset = true))
    }

    @Test
    fun achievedRouteReportsFailureHonestly() {
        assertEquals(
            AudioDeviceRoute.BLUETOOTH,
            AudioRoutingPolicy.achievedRoute(
                AudioDeviceRoute.BLUETOOTH, success = true, previous = AudioDeviceRoute.EARPIECE
            )
        )
        assertEquals(
            AudioDeviceRoute.EARPIECE,
            AudioRoutingPolicy.achievedRoute(
                AudioDeviceRoute.BLUETOOTH, success = false, previous = AudioDeviceRoute.EARPIECE
            )
        )
    }

    @Test
    fun proximityOnlyOnEarpieceDuringCall() {
        assertTrue(AudioRoutingPolicy.proximityShouldHold(AudioDeviceRoute.EARPIECE, callActive = true))
        assertFalse(AudioRoutingPolicy.proximityShouldHold(AudioDeviceRoute.SPEAKERPHONE, callActive = true))
        assertFalse(AudioRoutingPolicy.proximityShouldHold(AudioDeviceRoute.BLUETOOTH, callActive = true))
        assertFalse(AudioRoutingPolicy.proximityShouldHold(AudioDeviceRoute.WIRED_HEADSET, callActive = true))
        assertFalse(AudioRoutingPolicy.proximityShouldHold(AudioDeviceRoute.EARPIECE, callActive = false))
    }
}
