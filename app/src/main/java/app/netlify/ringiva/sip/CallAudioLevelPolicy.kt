package app.netlify.ringiva.sip

/**
 * Pure call-audio level decisions (FIX 1.1.24), kept Android-free so
 * they are unit-testable on the JVM.
 *
 * Direction mapping on the CALL media port, per the official PJSUA2
 * docs (https://www.pjsip.org/pjsip/docs/html/classpj_1_1AudioMedia.htm):
 * - `AudioMedia.adjustTxLevel(level)` — "Adjust the signal level to
 *   be received from this media port (to the bridge)". On the call
 *   port that is the REMOTE voice entering the bridge toward the
 *   playback device = what Samim hears (listening level).
 * - `AudioMedia.adjustRxLevel(level)` — "Adjust the signal level to
 *   be transmitted from the bridge to this media port". On the call
 *   port that is the MIC audio sent to the remote party.
 *
 * The code previously assumed the opposite (inherited from DialDuo,
 * whose identical code carries an "empirically verified / do not
 * swap" comment; the PJSUA C API names the same two knobs oppositely,
 * which is the likely origin of the confusion). Result: Mute silenced
 * what Samim heard while his mic stayed open — proven on his phone
 * and by the docs. Every call-port level site goes through this
 * policy so the mapping cannot drift between sites again.
 */
object CallAudioLevelPolicy {

    /**
     * Level for mic → remote (call port `adjustRxLevel`): 0 while
     * muted, the mic gain otherwise. Listening is never touched by
     * mute.
     */
    fun micToRemoteLevel(isMuted: Boolean, micGain: Float): Float =
        if (isMuted) 0f else micGain

    /**
     * Level for remote → us (call port `adjustTxLevel`): the
     * listening level, independent of mute state.
     */
    fun remoteToUsLevel(listeningLevel: Float): Float = listeningLevel
}
