package app.netlify.ringiva.audio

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

/** The Speaker button's route list, in tap order: Earpiece (normal
 *  speaker) → Loudspeaker → Bluetooth. Bluetooth is in the list ONLY
 *  when a Bluetooth audio device is actually connected — it is never
 *  shown (not even as a greyed-out entry) when nothing is connected. */
fun speakerRouteList(bluetoothConnected: Boolean): List<AudioDeviceRoute> =
    if (bluetoothConnected) {
        listOf(AudioDeviceRoute.EARPIECE, AudioDeviceRoute.SPEAKERPHONE, AudioDeviceRoute.BLUETOOTH)
    } else {
        listOf(AudioDeviceRoute.EARPIECE, AudioDeviceRoute.SPEAKERPHONE)
    }

/** One tap on the Speaker button: Earpiece → Loudspeaker → Bluetooth
 *  → Earpiece. A route the button does not know (e.g. a wired headset)
 *  wraps back to Earpiece. Pure function — see AudioRouteCycleTest. */
fun nextSpeakerRoute(current: AudioDeviceRoute, bluetoothConnected: Boolean): AudioDeviceRoute {
    val routes = speakerRouteList(bluetoothConnected)
    val index = routes.indexOf(current)
    return if (index >= 0 && index < routes.size - 1) routes[index + 1] else routes[0]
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

    /** Routes the Speaker button offers — its tap cycle AND its
     *  long-press chooser. Same list as speakerRouteList(), kept as a
     *  flow so the chooser updates the moment a Bluetooth device
     *  connects or disconnects. Bluetooth is in this list ONLY while
     *  a Bluetooth audio device is actually connected. */
    private val _speakerRoutes = MutableStateFlow<List<AudioDeviceRoute>>(speakerRouteList(false))
    val speakerRoutes: StateFlow<List<AudioDeviceRoute>> = _speakerRoutes.asStateFlow()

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
                    "Ringiva:ProximityScreenOff"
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
                        // FIX (1.1.25, M-19): A2DP-only devices cannot
                        // carry call audio and no longer count as
                        // call Bluetooth (AudioRoutingPolicy).
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_BLE_HEADSET -> {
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
                    if (d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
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
        _speakerRoutes.value = speakerRouteList(btConnected)

        // If active route was Bluetooth but disconnected, revert to earpiece
        if (_currentRoute.value == AudioDeviceRoute.BLUETOOTH && !btConnected) {
            setRoute(AudioDeviceRoute.EARPIECE)
        }
    }

    /**
     * FIX (1.1.25, m-07): the proximity screen-off lock is held only
     * on the earpiece during a live call (AudioRoutingPolicy), with
     * no 10-minute cap — the old route-blind acquire blanked speaker/
     * Bluetooth calls near the face and expired mid-call on long
     * earpiece calls. This is the single proximity implementation
     * (the SipWakeLockManager duplicate is deleted).
     */
    private fun updateProximityLock(route: AudioDeviceRoute, callActive: Boolean) {
        val shouldHold = AudioRoutingPolicy.proximityShouldHold(route, callActive)
        try {
            if (shouldHold) {
                if (proximitySensor != null) {
                    sensorManager?.registerListener(this, proximitySensor, SensorManager.SENSOR_DELAY_NORMAL)
                }
                if (proximityWakeLock?.isHeld == false) {
                    proximityWakeLock?.acquire()
                }
            } else {
                sensorManager?.unregisterListener(this)
                if (proximityWakeLock?.isHeld == true) {
                    proximityWakeLock?.release()
                }
                _isNearFace.value = false
            }
        } catch (e: Exception) {
            Log.w(TAG, "updateProximityLock failed: ${e.message}")
        }
    }

    fun startCallAudio() {
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            updateAvailableRoutes()
            // Do NOT clobber a route the user already chose (e.g. the
            // speaker, turned on while the phone was still ringing):
            // the AudioManager device state is the truth. Before this,
            // startCallAudio() always forced EARPIECE here, so a
            // speaker switched on during ringing was lost the moment
            // the call connected. Only apply the default (Bluetooth
            // if connected, else earpiece) when nothing was chosen.
            // FIX (1.1.25, M-19): an explicit preference (including
            // earpiece) wins over auto-Bluetooth here too — the old
            // code auto-selected Bluetooth whenever connected.
            val preferred = app.netlify.ringiva.sip.SipEngine.preferredAudioRoute
            val target = AudioRoutingPolicy.defaultRoute(
                preferred = preferred,
                speakerOn = audioManager.isSpeakerphoneOn,
                bluetoothCallCapable = _isBluetoothConnected.value
            )
            when {
                target == null -> Unit // wired: OS owns the path
                target == AudioDeviceRoute.SPEAKERPHONE &&
                    audioManager.isSpeakerphoneOn && preferred == null ->
                    _currentRoute.value = AudioDeviceRoute.SPEAKERPHONE
                else -> setRoute(target)
            }
            updateProximityLock(_currentRoute.value, callActive = true)
        } catch (e: Exception) {
            Log.e(TAG, "startCallAudio error: ${e.message}")
        }
    }

    fun stopCallAudio() {
        try {
            updateProximityLock(_currentRoute.value, callActive = false)
            // Next call starts from the default route again (FIX 1.1.23).
            app.netlify.ringiva.sip.SipEngine.setPreferredAudioRoute(null)
            _currentRoute.value = AudioDeviceRoute.EARPIECE
            _isNearFace.value = false
            // FIX (1.1.23, DialDuo 9a6e550): the AudioManager reset is
            // delayed 500 ms and skipped if a new call started inside
            // the window — an immediate reset tore down a successor
            // call's audio mode. Proximity/route state above stays
            // immediate; only the AudioManager mode/device reset waits.
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (app.netlify.ringiva.sip.SipEngine.activeCall.value != null ||
                    app.netlify.ringiva.sip.SipEngine.incomingCall.value != null
                ) {
                    Log.d(TAG, "stopCallAudio reset skipped: a new call is live")
                    return@postDelayed
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        audioManager.clearCommunicationDevice()
                    }
                    audioManager.mode = AudioManager.MODE_NORMAL
                    audioManager.isSpeakerphoneOn = false
                    try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                    audioManager.isBluetoothScoOn = false
                } catch (e: Exception) {
                    Log.e(TAG, "stopCallAudio delayed reset error: ${e.message}")
                }
            }, 500L)
        } catch (e: Exception) {
            Log.e(TAG, "stopCallAudio error: ${e.message}")
        }
    }

    /**
     * Routes call audio to [route] and returns the ACHIEVED route
     * (FIX 1.1.25, M-19): setCommunicationDevice results are honoured
     * — the old code ignored the Boolean and reported the requested
     * route even when the OS refused it, so the UI showed
     * Speaker/Bluetooth while audio stayed elsewhere. Session flags
     * are synced from the achieved route so the call screen, the
     * notification path and this manager cannot disagree.
     */
    fun setRoute(route: AudioDeviceRoute): AudioDeviceRoute {
        val previousRoute = _currentRoute.value
        var success = false
        try {
            when (route) {
                AudioDeviceRoute.EARPIECE -> {
                    success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val earpiece = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                        }
                        if (earpiece != null) {
                            audioManager.setCommunicationDevice(earpiece)
                        } else {
                            audioManager.clearCommunicationDevice()
                            true
                        }
                    } else true
                    if (success) {
                        audioManager.isSpeakerphoneOn = false
                        try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                        audioManager.isBluetoothScoOn = false
                    }
                }
                AudioDeviceRoute.SPEAKERPHONE -> {
                    success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val speaker = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                        }
                        speaker != null && audioManager.setCommunicationDevice(speaker)
                    } else true
                    if (success) {
                        audioManager.isSpeakerphoneOn = true
                        try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                        audioManager.isBluetoothScoOn = false
                    }
                }
                AudioDeviceRoute.BLUETOOTH -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        // SCO/BLE only: an A2DP device cannot carry
                        // call audio (M-19).
                        val btDevice = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                        }
                        success = btDevice != null &&
                            audioManager.setCommunicationDevice(btDevice)
                        if (btDevice == null) {
                            Log.w(TAG, "No Bluetooth communication device found")
                        }
                    } else {
                        success = try {
                            audioManager.startBluetoothSco()
                            audioManager.isBluetoothScoOn = true
                            true
                        } catch (e: Exception) {
                            Log.w(TAG, "startBluetoothSco failed: ${e.message}")
                            false
                        }
                    }
                    if (success) audioManager.isSpeakerphoneOn = false
                }
                AudioDeviceRoute.WIRED_HEADSET -> {
                    success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val wired = audioManager.availableCommunicationDevices.find {
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                        }
                        wired != null && audioManager.setCommunicationDevice(wired)
                    } else true
                    if (success) {
                        audioManager.isSpeakerphoneOn = false
                        try { audioManager.stopBluetoothSco() } catch (_: Exception) {}
                        audioManager.isBluetoothScoOn = false
                    }
                }
            }
            val achieved = AudioRoutingPolicy.achievedRoute(route, success, previousRoute)
            _currentRoute.value = achieved
            if (!success) {
                Log.w(TAG, "setRoute($route) not achieved; staying on $previousRoute")
            }
            // Remember the ACHIEVED route as the user's preference so
            // routeAudioToDefault cannot override it (e.g.
            // auto-Bluetooth over an explicit earpiece choice) when
            // the call connects. Single choke point: toggle, chooser
            // and programmatic sets all pass through here.
            app.netlify.ringiva.sip.SipEngine.setPreferredAudioRoute(achieved)
            // Sync session flags from the achieved route (M-19).
            app.netlify.ringiva.sip.SipEngine.updateActiveCallSession {
                it.copy(
                    isSpeakerOn = achieved == AudioDeviceRoute.SPEAKERPHONE,
                    isBluetoothOn = achieved == AudioDeviceRoute.BLUETOOTH
                )
            }
            updateProximityLock(
                achieved,
                callActive = app.netlify.ringiva.sip.SipEngine.activeCall.value != null ||
                    app.netlify.ringiva.sip.SipEngine.incomingCall.value != null
            )
            // Route-change audio repair: after the OS settles on the
            // new communication device (150 ms), rebuild the PJSIP
            // bridge so audio survives the switch. Only when a call is
            // live and the route actually changed.
            val session = app.netlify.ringiva.sip.SipEngine.activeCall.value
            if (session != null && achieved != previousRoute) {
                val callIdInt = session.callId.toIntOrNull()
                if (callIdInt != null) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        if (app.netlify.ringiva.sip.SipEngine.activeCall.value?.callId == session.callId) {
                            app.netlify.ringiva.sip.SipEngine
                                .reopenAndBridgeCallAudio(callIdInt, "route-change")
                        }
                    }, 150L)
                }
            }
            return achieved
        } catch (e: Exception) {
            Log.e(TAG, "setRoute error: ${e.message}")
            return previousRoute
        }
    }

    fun toggleRoute(): AudioDeviceRoute {
        updateAvailableRoutes()
        // Cycle ONLY the Speaker button's three routes (Earpiece →
        // Loudspeaker → Bluetooth → Earpiece). A wired headset is
        // never in this cycle — the user asked for exactly these
        // three routes on this button. Bluetooth is skipped here
        // when nothing is connected (nextSpeakerRoute).
        val nextRoute = nextSpeakerRoute(_currentRoute.value, _isBluetoothConnected.value)
        // Return the achieved route, not the requested one (M-19).
        return setRoute(nextRoute)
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
