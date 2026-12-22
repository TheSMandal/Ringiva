package app.netlify.ringiva.data.preferences

/**
 * Pure echo-cancellation decisions (FIX 1.1.23), kept Android-free so
 * they are unit-testable on the JVM (same pattern as
 * RegistrationHealthPolicy / KeepAliveRestartPolicy).
 *
 * Background: PJSIP's bundled Speex software canceller ran on top of
 * the phone HAL's own AEC/NS/AGC and double-processed the TX path —
 * the remote party heard the voice garbled/cut/tangled on both
 * earpiece and loudspeaker. Software EC is therefore OFF by default
 * (DialDuo parity); the Settings → Call Quality toggle can still turn
 * it on if loudspeaker echo returns.
 */
object EchoCancellationPolicy {

    /** Speex canceller tail applied when the user turns AEC on.
     *  200 ms is the pjsua default tail. */
    const val EC_TAIL_MS = 200L

    /** Tail the engine should have for the given preference. */
    fun desiredTailMs(enabled: Boolean): Long = if (enabled) EC_TAIL_MS else 0L

    /**
     * One-time v1.1.23 migration decision: the old shipped default was
     * ON (the defect state), so the saved preference is reset to OFF
     * exactly once, on the first launch that has not run the migration
     * yet. After that the user's own choice sticks.
     */
    fun shouldResetPreference(migrationDone: Boolean): Boolean = !migrationDone

    /**
     * Whether AudDevManager.setEcOptions must be called. It restarts
     * the sound device, so it runs ONLY when the desired tail differs
     * from the device's actual current tail (null = unknown, apply to
     * be sure). In the default state (desired 0, device already 0)
     * this is false and the device is never restarted for EC.
     */
    fun shouldApply(desiredTailMs: Long, currentTailMs: Long?): Boolean =
        currentTailMs == null || currentTailMs != desiredTailMs
}
