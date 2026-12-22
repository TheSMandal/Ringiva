package app.netlify.ringiva

import app.netlify.ringiva.audio.AudioDeviceRoute
import app.netlify.ringiva.data.preferences.EchoCancellationPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.23): TX audio garbling. PJSIP's bundled Speex software
 * canceller (ecTailLen 200, shipped ON since 1.1.8) ran on top of the
 * phone HAL's own AEC/NS/AGC and double-processed the TX path — the
 * remote party heard the voice garbled/cut/tangled on both earpiece
 * and loudspeaker. v1.1.23 turned software EC OFF by default;
 * Samim's phone test confirmed clear speech but a slight echo, and
 * he ordered echo cancellation ON by default. FIX (1.1.24): AEC ON
 * by default with a route-aware tail — full 200 ms only on the
 * loudspeaker, gentle 80 ms on earpiece/wired/Bluetooth/unknown —
 * the saved preference is reset to ON exactly once, the Settings
 * toggle still turns software EC fully off, and setEcOptions (which
 * restarts the sound device) runs only when the desired tail differs
 * from the device's actual tail. Pure-logic tests of those
 * decisions; the audio result itself is proven only by a real call
 * on the phone — stated plainly.
 */
class EchoCancellationPolicyTest {

    @Test
    fun testToggleOffIsZeroOnEveryRoute() {
        for (route in AudioDeviceRoute.values()) {
            assertEquals(0L, EchoCancellationPolicy.desiredTailMs(enabled = false, route))
        }
        assertEquals(0L, EchoCancellationPolicy.desiredTailMs(enabled = false, route = null))
    }

    @Test
    fun testToggleOnLoudspeakerIsFullTail() {
        assertEquals(200L, EchoCancellationPolicy.desiredTailMs(
            enabled = true, AudioDeviceRoute.SPEAKERPHONE))
        assertEquals(200L, EchoCancellationPolicy.EC_TAIL_SPEAKER_MS)
    }

    @Test
    fun testToggleOnEarpieceWiredBluetoothIsGentleTail() {
        for (route in listOf(
            AudioDeviceRoute.EARPIECE,
            AudioDeviceRoute.WIRED_HEADSET,
            AudioDeviceRoute.BLUETOOTH
        )) {
            assertEquals(80L, EchoCancellationPolicy.desiredTailMs(enabled = true, route))
        }
        assertEquals(80L, EchoCancellationPolicy.EC_TAIL_GENTLE_MS)
    }

    @Test
    fun testToggleOnUnknownRouteIsGentleNeverFull() {
        // Unknown route must never default to the 200 ms configuration
        // that garbled TX speech.
        assertEquals(80L, EchoCancellationPolicy.desiredTailMs(enabled = true, route = null))
    }

    @Test
    fun testMigrationResetsToOnExactlyOnce() {
        // First launch of 1.1.24 (migration not done): reset to ON,
        // undoing v1.1.23's reset-to-OFF per Samim's order.
        assertTrue(EchoCancellationPolicy.shouldResetPreferenceToOn(migrationDone = false))
        // Every later launch: the user's own choice sticks.
        assertFalse(EchoCancellationPolicy.shouldResetPreferenceToOn(migrationDone = true))
    }

    @Test
    fun testNoDeviceRestartWhenTailAlreadyMatches() {
        // Earpiece call already at the gentle tail; loudspeaker call
        // already at the full tail; toggle off already at 0.
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(true, AudioDeviceRoute.EARPIECE),
            currentTailMs = 80L))
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(true, AudioDeviceRoute.SPEAKERPHONE),
            currentTailMs = 200L))
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(false, AudioDeviceRoute.EARPIECE),
            currentTailMs = 0L))
    }

    @Test
    fun testRouteSwitchSameTailNoRestart() {
        // Earpiece -> Bluetooth (both gentle 80): no setEcOptions, no
        // device restart.
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(true, AudioDeviceRoute.BLUETOOTH),
            currentTailMs = 80L))
        // Wired -> earpiece: same.
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(true, AudioDeviceRoute.EARPIECE),
            currentTailMs = 80L))
    }

    @Test
    fun testApplyWhenStateDiffers() {
        // Route switch earpiece <-> loudspeaker changes the tail:
        // exactly one apply each way.
        assertTrue(EchoCancellationPolicy.shouldApply(200L, currentTailMs = 80L))
        assertTrue(EchoCancellationPolicy.shouldApply(80L, currentTailMs = 200L))
        // Toggle on from off, and off from on.
        assertTrue(EchoCancellationPolicy.shouldApply(80L, currentTailMs = 0L))
        assertTrue(EchoCancellationPolicy.shouldApply(0L, currentTailMs = 80L))
        assertTrue(EchoCancellationPolicy.shouldApply(0L, currentTailMs = 200L))
    }

    @Test
    fun testApplyWhenCurrentUnknown() {
        // Readback failed (null): apply to be sure the state is right.
        assertTrue(EchoCancellationPolicy.shouldApply(0L, currentTailMs = null))
        assertTrue(EchoCancellationPolicy.shouldApply(80L, currentTailMs = null))
        assertTrue(EchoCancellationPolicy.shouldApply(200L, currentTailMs = null))
    }
}
