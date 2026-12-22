package app.netlify.ringiva

import app.netlify.ringiva.sip.AudioReopenPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioReopenPolicyTest {

    @Test
    fun healthyDevicesAreNeverRestarted() {
        assertFalse(AudioReopenPolicy.shouldRestartAudioDevices(hasCapture = true, hasPlayback = true))
    }

    @Test
    fun missingCaptureRestarts() {
        assertTrue(AudioReopenPolicy.shouldRestartAudioDevices(hasCapture = false, hasPlayback = true))
    }

    @Test
    fun missingPlaybackRestarts() {
        assertTrue(AudioReopenPolicy.shouldRestartAudioDevices(hasCapture = true, hasPlayback = false))
    }

    @Test
    fun bothMissingRestarts() {
        assertTrue(AudioReopenPolicy.shouldRestartAudioDevices(hasCapture = false, hasPlayback = false))
    }
}
