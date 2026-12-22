package app.netlify.ringiva.data.preferences

import app.netlify.ringiva.audio.AudioDeviceRoute

/**
 * Pure echo-cancellation decisions (FIX 1.1.23, revised 1.1.24), kept
 * Android-free so they are unit-testable on the JVM (same pattern as
 * RegistrationHealthPolicy / KeepAliveRestartPolicy).
 *
 * Background: PJSIP's bundled Speex software canceller at the full
 * 200 ms tail ran on top of the phone HAL's own AEC/NS/AGC and
 * double-processed the TX path — the remote party heard the voice
 * garbled/cut/tangled on both earpiece and loudspeaker. v1.1.23
 * therefore turned software EC OFF by default; Samim's phone test of
 * that build confirmed clear speech but a slight echo remained, and
 * he ordered echo cancellation ON by default. This PJSIP generation
 * has no ecOptions flag to keep Speex AEC while disabling its
 * preprocess/suppressor (denoise/AGC are compile-time in the .so), so
 * the only runtime levers are tail length and on/off. The tail is
 * therefore route-aware: full 200 ms only on the loudspeaker (where
 * the acoustic echo path is worst), a gentle 80 ms on
 * earpiece/wired/Bluetooth so speech stays clear. The Settings →
 * Call Quality toggle still turns software EC fully off.
 */
object EchoCancellationPolicy {

    /** Full Speex canceller tail for the loudspeaker route.
     *  200 ms is the pjsua default tail. */
    const val EC_TAIL_SPEAKER_MS = 200L

    /** Gentle tail for earpiece / wired / Bluetooth / unknown route:
     *  some cancellation for slight echo, far less adaptation span
     *  than the 200 ms configuration that garbled TX speech. */
    const val EC_TAIL_GENTLE_MS = 80L

    /**
     * Tail the engine should have for the given preference and audio
     * route. Toggle OFF always means 0 (software EC fully off, the
     * v1.1.23 behaviour). Toggle ON is route-aware; an unknown route
     * (null) gets the gentle tail — never default to the garbling
     * configuration.
     */
    fun desiredTailMs(enabled: Boolean, route: AudioDeviceRoute?): Long {
        if (!enabled) return 0L
        return if (route == AudioDeviceRoute.SPEAKERPHONE) {
            EC_TAIL_SPEAKER_MS
        } else {
            EC_TAIL_GENTLE_MS
        }
    }

    /**
     * One-time v1.1.24 migration decision: v1.1.23 reset the saved
     * preference to OFF; Samim ordered echo cancellation ON by
     * default, so the saved preference is reset to ON exactly once,
     * on the first launch that has not run this migration yet. After
     * that the user's own choice sticks.
     */
    fun shouldResetPreferenceToOn(migrationDone: Boolean): Boolean = !migrationDone

    /**
     * Whether AudDevManager.setEcOptions must be called. It restarts
     * the sound device, so it runs ONLY when the desired tail differs
     * from the device's actual current tail (null = unknown, apply to
     * be sure). Route switches earpiece↔loudspeaker change the
     * desired tail (80↔200) and therefore apply exactly once, before
     * re-bridging; a switch that keeps the same tail (e.g.
     * earpiece→Bluetooth, both gentle) never restarts the device.
     */
    fun shouldApply(desiredTailMs: Long, currentTailMs: Long?): Boolean =
        currentTailMs == null || currentTailMs != desiredTailMs
}
