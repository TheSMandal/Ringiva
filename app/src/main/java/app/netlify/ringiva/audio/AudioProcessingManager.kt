package app.netlify.ringiva.audio

import android.content.Context
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import app.netlify.ringiva.data.preferences.RingivaPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AudioProcessingFeatureStatus(
    val featureName: String,
    val isHardwareSupported: Boolean,
    val isEnabled: Boolean,
    val statusText: String, // e.g. "Active", "Controlled by Android/device", "Unsupported on this chip"
    val description: String
)

class AudioProcessingManager(
    context: Context,
    private val preferences: RingivaPreferences? = null
) {

    private val isAecSupported = try { AcousticEchoCanceler.isAvailable() } catch (_: Throwable) { false }
    private val isNsSupported = try { NoiseSuppressor.isAvailable() } catch (_: Throwable) { false }
    private val isAgcSupported = try { AutomaticGainControl.isAvailable() } catch (_: Throwable) { false }

    private val _features = MutableStateFlow<List<AudioProcessingFeatureStatus>>(emptyList())
    val features: StateFlow<List<AudioProcessingFeatureStatus>> = _features.asStateFlow()

    init {
        refreshStatuses()
    }

    fun refreshStatuses() {
        // The AEC status must reflect the REAL engine echo-canceller state
        // (the user's preference, applied to PJSIP via setEcOptions) — NOT
        // AcousticEchoCanceler.isAvailable(), which only says the device
        // claims to support AEC. Before this fix the screen claimed
        // "Hardware Accelerated (Active)" while the engine had EC disabled
        // (ecTailLen = 0) and the remote party heard their own voice echo.
        val ecEnabled = try { preferences?.isEchoCancellationEnabled() } catch (_: Throwable) { null } ?: false
        val list = listOf(
            AudioProcessingFeatureStatus(
                featureName = "Acoustic Echo Cancellation (AEC)",
                isHardwareSupported = isAecSupported,
                isEnabled = ecEnabled,
                statusText = if (ecEnabled) "Software EC On (Speex, route-aware tail)" else "Off — remote party may hear echo",
                description = "PJSIP software echo cancellation stops the remote party hearing their own voice back. Device hardware AEC available: ${if (isAecSupported) "yes" else "no"} (the engine EC above is what actually runs)."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Noise Suppression (NS)",
                isHardwareSupported = isNsSupported,
                isEnabled = false,
                statusText = if (isNsSupported) "Supported by this phone" else "Not reported by this phone",
                description = "Android/device may suppress background noise during calls; Ringiva does not switch this on itself."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Automatic Gain Control (AGC)",
                isHardwareSupported = isAgcSupported,
                isEnabled = false,
                statusText = if (isAgcSupported) "Supported by this phone" else "Not reported by this phone",
                description = "Android/device may standardize microphone volume during calls; Ringiva does not switch this on itself."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Telecom Audio Focus",
                isHardwareSupported = true,
                isEnabled = true,
                statusText = "Managed by Android Telecom",
                description = "Automatically ducks or pauses background media apps during VoIP calls."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Proximity Sensor (Screen Blank)",
                isHardwareSupported = true,
                isEnabled = true,
                statusText = "Controlled by Android/device",
                description = "Blanks the screen while the phone is against your face on earpiece calls. It does not mute the microphone."
            )
        )
        _features.value = list
    }
}
