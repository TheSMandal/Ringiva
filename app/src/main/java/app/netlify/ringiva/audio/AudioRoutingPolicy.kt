package app.netlify.ringiva.audio

/**
 * Pure audio-routing decisions (FIX 1.1.25, M-19/m-07), Android-free
 * for JVM tests. AudioRouteManager/SipAudioRouter execute these;
 * neither re-decides on its own.
 */
object AudioRoutingPolicy {

    /**
     * The route a connecting call should land on. An explicit user
     * preference always wins (an earpiece choice is never overridden
     * by auto-Bluetooth); WIRED_HEADSET returns null = do not reroute
     * (the OS owns the wired path). With no preference: keep a
     * loudspeaker already on, else Bluetooth when a call-capable
     * device is connected, else earpiece.
     */
    fun defaultRoute(
        preferred: AudioDeviceRoute?,
        speakerOn: Boolean,
        bluetoothCallCapable: Boolean
    ): AudioDeviceRoute? = when (preferred) {
        AudioDeviceRoute.WIRED_HEADSET -> null
        null -> when {
            speakerOn -> AudioDeviceRoute.SPEAKERPHONE
            bluetoothCallCapable -> AudioDeviceRoute.BLUETOOTH
            else -> AudioDeviceRoute.EARPIECE
        }
        else -> preferred
    }

    /**
     * M-19: only SCO/BLE-headset devices can carry call audio. An
     * A2DP-only device (music speaker/headphones without HFP) must
     * never count as call Bluetooth.
     */
    fun bluetoothCallCapable(hasSco: Boolean, hasBleHeadset: Boolean): Boolean =
        hasSco || hasBleHeadset

    /** The route state to report after a routing attempt: the
     *  requested route only when the OS actually achieved it. */
    fun achievedRoute(
        requested: AudioDeviceRoute,
        success: Boolean,
        previous: AudioDeviceRoute
    ): AudioDeviceRoute = if (success) requested else previous

    /**
     * m-07: the proximity screen-off lock is held only on the
     * earpiece during a live call. Speaker/Bluetooth/wired calls
     * must never blank near the face.
     */
    fun proximityShouldHold(route: AudioDeviceRoute, callActive: Boolean): Boolean =
        callActive && route == AudioDeviceRoute.EARPIECE
}
