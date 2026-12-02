package com.example.audio

import android.content.Context
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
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

class AudioProcessingManager(context: Context) {

    private val isAecSupported = try { AcousticEchoCanceler.isAvailable() } catch (_: Throwable) { false }
    private val isNsSupported = try { NoiseSuppressor.isAvailable() } catch (_: Throwable) { false }
    private val isAgcSupported = try { AutomaticGainControl.isAvailable() } catch (_: Throwable) { false }

    private val _features = MutableStateFlow<List<AudioProcessingFeatureStatus>>(emptyList())
    val features: StateFlow<List<AudioProcessingFeatureStatus>> = _features.asStateFlow()

    init {
        refreshStatuses()
    }

    fun refreshStatuses() {
        val list = listOf(
            AudioProcessingFeatureStatus(
                featureName = "Acoustic Echo Cancellation (AEC)",
                isHardwareSupported = isAecSupported,
                isEnabled = isAecSupported,
                statusText = if (isAecSupported) "Hardware Accelerated (Active)" else "Controlled by Android/device",
                description = "Eliminates acoustic feedback loop between microphone and speaker."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Noise Suppression (NS)",
                isHardwareSupported = isNsSupported,
                isEnabled = isNsSupported,
                statusText = if (isNsSupported) "Hardware Filter Active" else "Controlled by Android/device",
                description = "Suppresses ambient background noise and stationary room reverberation."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Automatic Gain Control (AGC)",
                isHardwareSupported = isAgcSupported,
                isEnabled = isAgcSupported,
                statusText = if (isAgcSupported) "Dynamic Gain Active" else "Controlled by Android/device",
                description = "Dynamically standardizes microphone input volume across varying distances."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Telecom Audio Focus",
                isHardwareSupported = true,
                isEnabled = true,
                statusText = "Managed by Android Telecom",
                description = "Automatically ducks or pauses background media apps during VoIP calls."
            ),
            AudioProcessingFeatureStatus(
                featureName = "Proximity Sensor Auto-Mute",
                isHardwareSupported = true,
                isEnabled = true,
                statusText = "Controlled by Android/device",
                description = "Disables touchscreen and screen display while phone is against user's face."
            )
        )
        _features.value = list
    }
}
