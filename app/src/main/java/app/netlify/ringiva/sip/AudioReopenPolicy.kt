package app.netlify.ringiva.sip

/**
 * Pure sound-device reopen decision (FIX 1.1.23, DialDuo 64434ec as
 * finalised by f69d4fc). Restarting the PJSIP sound device tears down
 * the conference-bridge startTransmit connections, so a healthy live
 * stream must never be restarted: reopen only when capture or
 * playback media is actually missing.
 */
object AudioReopenPolicy {

    fun shouldRestartAudioDevices(hasCapture: Boolean, hasPlayback: Boolean): Boolean =
        !hasCapture || !hasPlayback
}
