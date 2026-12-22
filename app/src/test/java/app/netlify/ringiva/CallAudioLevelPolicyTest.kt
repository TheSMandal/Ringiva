package app.netlify.ringiva

import app.netlify.ringiva.sip.CallAudioLevelPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.24): Mute acted on the wrong direction — pressing Mute
 * silenced what Samim heard while his voice still reached the other
 * party. Cause (proven on his phone + official PJSUA2 docs): on the
 * call media port, adjustTxLevel controls remote -> us (listening)
 * and adjustRxLevel controls mic -> remote; the code had them
 * swapped at all four level sites (inherited from DialDuo). These
 * tests pin the policy mapping; the audible result is proven only
 * by a real call on the phone — stated plainly.
 */
class CallAudioLevelPolicyTest {

    private val micGain = 1.15f
    private val listening = 1.4f

    @Test
    fun testMutedSilencesMicToRemote() {
        assertEquals(0f, CallAudioLevelPolicy.micToRemoteLevel(isMuted = true, micGain), 0f)
    }

    @Test
    fun testUnmutedRestoresMicGain() {
        // Unmute restores the 1.15 parity gain, not 1.0.
        assertEquals(1.15f, CallAudioLevelPolicy.micToRemoteLevel(isMuted = false, micGain), 0f)
    }

    @Test
    fun testListeningIndependentOfMute() {
        // Mute must never touch what Samim hears: the listening level
        // is the same muted or not (the policy takes no mute input).
        assertEquals(listening, CallAudioLevelPolicy.remoteToUsLevel(listening), 0f)
        assertEquals(0f, CallAudioLevelPolicy.remoteToUsLevel(0f), 0f)
        assertEquals(2f, CallAudioLevelPolicy.remoteToUsLevel(2f), 0f)
    }

    @Test
    fun testRouteSwitchAndHoldWhileMutedStayMuted() {
        // rebuildBridgeLocked / onCallMediaState re-apply levels from
        // the session mute state on route switch and unhold: while
        // muted the mic direction must re-apply as 0 every time, and
        // listening stays at its level.
        repeat(3) {
            assertEquals(0f, CallAudioLevelPolicy.micToRemoteLevel(isMuted = true, micGain), 0f)
            assertEquals(listening, CallAudioLevelPolicy.remoteToUsLevel(listening), 0f)
        }
    }

    @Test
    fun testNewCallStartsUnmuted() {
        // Session default isMuted=false: first level application of a
        // new call is mic at gain, listening at level.
        assertEquals(micGain, CallAudioLevelPolicy.micToRemoteLevel(isMuted = false, micGain), 0f)
        assertEquals(listening, CallAudioLevelPolicy.remoteToUsLevel(listening), 0f)
    }
}
