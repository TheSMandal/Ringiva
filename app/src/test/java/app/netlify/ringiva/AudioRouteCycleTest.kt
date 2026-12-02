package app.netlify.ringiva

import app.netlify.ringiva.audio.AudioDeviceRoute
import app.netlify.ringiva.audio.nextSpeakerRoute
import app.netlify.ringiva.audio.speakerRouteList
import org.junit.Assert.*
import org.junit.Test

/** The Speaker button is ONE 3-way button: a tap cycles Earpiece →
 *  Loudspeaker → Bluetooth → Earpiece. Bluetooth is in the cycle ONLY
 *  while a Bluetooth audio device is actually connected — it never
 *  appears (not even greyed out) when nothing is connected. */
class AudioRouteCycleTest {

    @Test
    fun testCycle_withoutBluetooth() {
        assertEquals(
            listOf(AudioDeviceRoute.EARPIECE, AudioDeviceRoute.SPEAKERPHONE),
            speakerRouteList(false)
        )
        assertEquals(AudioDeviceRoute.SPEAKERPHONE, nextSpeakerRoute(AudioDeviceRoute.EARPIECE, false))
        assertEquals(AudioDeviceRoute.EARPIECE, nextSpeakerRoute(AudioDeviceRoute.SPEAKERPHONE, false))
        // A route the button does not know wraps back to Earpiece.
        assertEquals(AudioDeviceRoute.EARPIECE, nextSpeakerRoute(AudioDeviceRoute.WIRED_HEADSET, false))
    }

    @Test
    fun testCycle_withBluetooth() {
        assertEquals(
            listOf(
                AudioDeviceRoute.EARPIECE,
                AudioDeviceRoute.SPEAKERPHONE,
                AudioDeviceRoute.BLUETOOTH
            ),
            speakerRouteList(true)
        )
        assertEquals(AudioDeviceRoute.SPEAKERPHONE, nextSpeakerRoute(AudioDeviceRoute.EARPIECE, true))
        assertEquals(AudioDeviceRoute.BLUETOOTH, nextSpeakerRoute(AudioDeviceRoute.SPEAKERPHONE, true))
        assertEquals(AudioDeviceRoute.EARPIECE, nextSpeakerRoute(AudioDeviceRoute.BLUETOOTH, true))
    }

    @Test
    fun testCycle_bluetoothNeverAppearsWhenDisconnected() {
        // Bluetooth must not appear anywhere when nothing is connected:
        // not in the list, and no tap can ever land on it.
        assertFalse(speakerRouteList(false).contains(AudioDeviceRoute.BLUETOOTH))
        var route = AudioDeviceRoute.EARPIECE
        repeat(6) { route = nextSpeakerRoute(route, false) }
        assertNotEquals(AudioDeviceRoute.BLUETOOTH, route)
    }
}
