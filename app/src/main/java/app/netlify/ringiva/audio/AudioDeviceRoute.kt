package app.netlify.ringiva.audio

/**
 * Call audio route (moved to its own file in 1.1.23 so the pure
 * CallVolumePolicy and its tests do not drag in AudioRouteManager's
 * Android dependencies; same package, same values, no behaviour
 * change).
 */
enum class AudioDeviceRoute {
    EARPIECE,
    SPEAKERPHONE,
    BLUETOOTH,
    WIRED_HEADSET
}
