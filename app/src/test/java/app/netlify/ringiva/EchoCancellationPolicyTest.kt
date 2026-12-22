package app.netlify.ringiva

import app.netlify.ringiva.data.preferences.EchoCancellationPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.23): TX audio garbling. PJSIP's bundled Speex software
 * canceller (ecTailLen 200, shipped ON since 1.1.8) ran on top of the
 * phone HAL's own AEC/NS/AGC and double-processed the TX path — the
 * remote party heard the voice garbled/cut/tangled on both earpiece
 * and loudspeaker. Software EC is now OFF by default (DialDuo parity),
 * the saved preference is reset to OFF exactly once, the Settings
 * toggle stays, and setEcOptions (which restarts the sound device)
 * runs only when the desired tail differs from the device's actual
 * tail. Pure-logic tests of those decisions; the audio result itself
 * is proven only by a real call on the phone — stated plainly.
 */
class EchoCancellationPolicyTest {

    @Test
    fun testDesiredTailOffIsZero() {
        assertEquals(0L, EchoCancellationPolicy.desiredTailMs(enabled = false))
    }

    @Test
    fun testDesiredTailOnIs200() {
        assertEquals(200L, EchoCancellationPolicy.desiredTailMs(enabled = true))
        assertEquals(200L, EchoCancellationPolicy.EC_TAIL_MS)
    }

    @Test
    fun testMigrationResetsExactlyOnce() {
        // First launch of 1.1.23 (migration not done): reset to OFF.
        assertTrue(EchoCancellationPolicy.shouldResetPreference(migrationDone = false))
        // Every later launch: the user's own choice sticks.
        assertFalse(EchoCancellationPolicy.shouldResetPreference(migrationDone = true))
    }

    @Test
    fun testNoDeviceRestartInDefaultState() {
        // Default: preference off (desired 0), device already at
        // medConfig tail 0 → setEcOptions must NOT be called.
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(false), currentTailMs = 0L))
    }

    @Test
    fun testNoDeviceRestartWhenAlreadyOn() {
        // User enabled AEC and the device already runs the 200 ms tail.
        assertFalse(EchoCancellationPolicy.shouldApply(
            EchoCancellationPolicy.desiredTailMs(true), currentTailMs = 200L))
    }

    @Test
    fun testApplyWhenStateDiffers() {
        // Toggle on from off, and off from on: exactly one apply each.
        assertTrue(EchoCancellationPolicy.shouldApply(200L, currentTailMs = 0L))
        assertTrue(EchoCancellationPolicy.shouldApply(0L, currentTailMs = 200L))
    }

    @Test
    fun testApplyWhenCurrentUnknown() {
        // Readback failed (null): apply to be sure the state is right.
        assertTrue(EchoCancellationPolicy.shouldApply(0L, currentTailMs = null))
        assertTrue(EchoCancellationPolicy.shouldApply(200L, currentTailMs = null))
    }
}
