package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioDeviceRoute {
    EARPIECE,
    SPEAKERPHONE,
    BLUETOOTH,
    WIRED_HEADSET
}

class AudioRouteManager(private val context: Context) : SensorEventListener {

    private val TAG = "AudioRouteManager"
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private var proximityWakeLock: PowerManager.WakeLock? = null

    private val _currentRoute = MutableStateFlow(AudioDeviceRoute.EARPIECE)
    val currentRoute: StateFlow<AudioDeviceRoute> = _currentRoute.asStateFlow()

    private val _availableRoutes = MutableStateFlow<List<AudioDeviceRoute>>(listOf(AudioDeviceRoute.EARPIECE, AudioDeviceRoute.SPEAKERPHONE))
    val availableRoutes: StateFlow<List<AudioDeviceRoute>> = _availableRoutes.asStateFlow()

    private val _isBluetoothConnected = MutableStateFlow(false)
    val isBluetoothConnected: StateFlow<Boolean> = _isBluetoothConnected.asStateFlow()

    private val _isNearFace = MutableStateFlow(false)
    val isNearFace: StateFlow<Boolean> = _isNearFace.asStateFlow()

    private val audioDeviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                    val state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_ERROR)
                    if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                        _currentRoute.value = AudioDeviceRoute.BLUETOOTH
                    } else if (state == AudioManager.SCO_AUDIO_STATE_DISCONNECTED) {
                        if (_currentRoute.value == AudioDeviceRoute.BLUETOOTH) {
                            _currentRoute.value = AudioDeviceRoute.EARPIECE
                        }
                    }
                    updateAvailableRoutes()
                }
                Intent.ACTION_HEADSET_PLUG -> {
                    updateAvailableRoutes()
                }
                "android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED",
                "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED" -> {
                    updateAvailableRoutes()
                }
            }
        }
    }

    init {
        try {
            if (powerManager != null && powerManager.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                @Suppress("DEPRECATION")
                proximityWakeLock = powerManager.newWakeLock(
                    PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                    "Voiphone:ProximityScreenOff"
                )
            }
        } catch (_: Exception) {}

        val filter = IntentFilter().apply {
            addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction("android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
        }
        try {
            context.registerReceiver(audioDeviceReceiver, filter)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register audio device receiver: ${e.message}")
        }
        updateAvailableRoutes()
    }

    fun updateAvailableRoutes() {
        val routes = mutableListOf(AudioDeviceRoute.EARPIECE, AudioDeviceRoute.SPEAKERPHONE)
        var btConnected = false

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                for (d in devices) {
                    when (d.type) {
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_BLE_HEADSET,
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> {
                            btConnected = true
                            if (!routes.contains(AudioDeviceRoute.BLUETOOTH)) {
                                routes.add(AudioDeviceRoute.BLUETOOTH)
                            }
                        }
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> {
                            if (!routes.contains(AudioDeviceRoute.WIRED_HEADSET)) {
                                routes.add(AudioDeviceRoute.WIRED_HEADSET)
                            }
                        }
                    }
                }
            } else {
                val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                for (d in outputs) {
                    if (d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                        btConnected = true
                        if (!routes.contains(AudioDeviceRoute.BLUETOOTH)) {
                            routes.add(AudioDeviceRoute.BLUETOOTH)
                        }
                    } else if (d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
                        if (!routes.contains(AudioDeviceRoute.WIRED_HEADSET)) {
                            routes.add(AudioDeviceRoute.WIRED_HEADSET)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error checking audio devices: ${e.message}")
        }

        _isBluetoothConnected.value = btConnected
        _availableRoutes.value = routes

        // If active route was Bluetooth but disconnected, revert to earpiece
        if (_currentRoute.value == AudioDeviceRoute.BLUETOOTH && !btConnected) {
            setRoute(AudioDeviceRoute.EARPIECE)
        }
    }

    fun startCallAudio() {
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (proximitySensor != null) {
                sensorManager?.registerListener(this, proximitySensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
            if (proximityWakeLock?.isHeld == false) {
                try { proximityWakeLock?.acquire(10 * 60 * 1000L) } catch (_: Exception) {}
            }
            updateAvailableRoutes()
            // Do NOT clobber a route the user already chose (e.g. the
            // speaker, turned on while the phone was still ringing):
            // the AudioManager device state is the truth. Before this,
            // startCallAudio() always forced EARPIECE here, so a
            // speaker switched on during ringing was lost the moment
            // the call connected. Only apply the default (Bluetooth
            // if connected, else earpiece) when nothing was chosen.
            if (audioManager.isSpeakerphoneOn) {
                _currentRoute.value = AudioDeviceRoute.SPEAKERPHONE
            } else if (_isBluetoothConnected.value) {
                setRoute(AudioDeviceRoute.BLUETOOTH)
            } else {
                setRoute(AudioDeviceRoute.EARPIECE)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startCallAudio error: ${e.message}")
        }
    }

    fun stopCallAudio() {
        try {
            sensorManager?.unregisterListener(this)
            if (proximityWakeLock?.isHeld == true) {
                try { proximityWakeLock?.release() } catch (_: Exception) {}
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
            audioManager.isSpeakerphoneOn = false
            try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
            audioManager.isBluetoothScoOn = false
            _currentRoute.value = AudioDeviceRoute.EARPIECE
            _isNearFace.value = false
        } catch (e: Exception) {
            Log.e(TAG, "stopCallAudio error: ${e.message}")
        }
    }

    fun setRoute(route: AudioDeviceRoute) {
        try {
            when (route) {
                AudioDeviceRoute.EARPIECE -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val earpiece = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                        }
                        if (earpiece != null) {
                            audioManager.setCommunicationDevice(earpiece)
                        } else {
                            audioManager.clearCommunicationDevice()
                        }
                    }
                    audioManager.isSpeakerphoneOn = false
                    try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                    audioManager.isBluetoothScoOn = false
                    _currentRoute.value = AudioDeviceRoute.EARPIECE
                }
                AudioDeviceRoute.SPEAKERPHONE -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val speaker = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                        }
                        if (speaker != null) {
                            audioManager.setCommunicationDevice(speaker)
                        }
                    }
                    audioManager.isSpeakerphoneOn = true
                    try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                    audioManager.isBluetoothScoOn = false
                    _currentRoute.value = AudioDeviceRoute.SPEAKERPHONE
                }
                AudioDeviceRoute.BLUETOOTH -> {
                    audioManager.isSpeakerphoneOn = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val btDevice = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        }
                        if (btDevice != null) {
                            audioManager.setCommunicationDevice(btDevice)
                            _currentRoute.value = AudioDeviceRoute.BLUETOOTH
                        } else {
                            Log.w(TAG, "No Bluetooth communication device found")
                        }
                    } else {
                        try {
                            audioManager.startBluetoothSco()
                            audioManager.isBluetoothScoOn = true
                            _currentRoute.value = AudioDeviceRoute.BLUETOOTH
                        } catch (e: Exception) {
                            Log.w(TAG, "startBluetoothSco failed: ${e.message}")
                        }
                    }
                }
                AudioDeviceRoute.WIRED_HEADSET -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val wired = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                        }
                        if (wired != null) {
                            audioManager.setCommunicationDevice(wired)
                        }
                    }
                    audioManager.isSpeakerphoneOn = false
                    try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                    audioManager.isBluetoothScoOn = false
                    _currentRoute.value = AudioDeviceRoute.WIRED_HEADSET
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "setRoute error: ${e.message}")
        }
    }

    fun toggleRoute(): AudioDeviceRoute {
        updateAvailableRoutes()
        val available = _availableRoutes.value
        val currentIndex = available.indexOf(_currentRoute.value)
        val nextIndex = if (currentIndex >= 0 && currentIndex < available.size - 1) currentIndex + 1 else 0
        val nextRoute = available[nextIndex]
        setRoute(nextRoute)
        return nextRoute
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_PROXIMITY) {
            val distance = event.values[0]
            val maxRange = proximitySensor?.maximumRange ?: 5.0f
            val isNear = distance < maxRange && distance < 4.0f
            _isNearFace.value = isNear
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
