package app.netlify.ringiva.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import app.netlify.ringiva.MainActivity
import app.netlify.ringiva.R
import app.netlify.ringiva.audio.AudioRouteManager
import app.netlify.ringiva.audio.RingtonePlayer
import app.netlify.ringiva.sip.CallState
import app.netlify.ringiva.sip.SipEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class VoipCallService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var sipEngine: SipEngine
    private lateinit var ringtonePlayer: RingtonePlayer
    private lateinit var audioRouteManager: AudioRouteManager
    private var hasCallStarted = false

    // Call id the full-screen incoming UI was already launched for, so
    // the incoming collector and the ACTION_INCOMING_CALL start do not
    // launch MainActivity twice for the same call. Reset when the call
    // ends (see observeCallStates / finishService).
    private var fullScreenLaunchedForCallId: String? = null

    // Call id call audio was already set up for. The active-call
    // collector below re-fires on EVERY _activeCall emission — and the
    // call timer updates the session once a second — so without this
    // guard startCallAudio() ran every second and forced the EARPIECE
    // route, switching a speaker the user had turned on straight back
    // off within a second (while the button still showed speaker on).
    // That is why the loudspeaker never sounded loud: the audio was
    // on the earpiece, not the speaker.
    private var audioStartedForCallId: String? = null

    companion object {
        private const val TAG = "VoipCallService"

        // FIX (1.1.23, DialDuo 0eae460): volume-key ringer silencing.
        // The running service registers how to silence its ringtone;
        // MainActivity's volume-key handler calls silenceRinger().
        // Silencing stops sound+vibration only — the call keeps
        // ringing visually and stays answerable, and the next call
        // rings again (startRinging runs fresh per incoming call).
        @Volatile
        private var silenceRingerHook: (() -> Unit)? = null

        fun silenceRinger() {
            try {
                silenceRingerHook?.invoke()
            } catch (_: Throwable) {}
        }
        const val CHANNEL_INCOMING_CALLS = "voiphone_incoming_calls"
        const val CHANNEL_ACTIVE_CALL = "voiphone_active_call"
        // DND-silenced incoming calls: low importance, no sound, no
        // vibration, no full-screen intent — the call waits quietly in
        // the shade until the user answers or it becomes a Missed call.
        const val CHANNEL_SILENT_CALLS = "voiphone_silent_calls"
        const val NOTIFICATION_ID_CALL = 1001

        // FIX (1.1.19): set by the start helpers — whether this start
        // must enter the foreground (and post a notification) or may
        // run as a plain background service with no notification at
        // all. EXTRA_FOREGROUND_MINIMAL marks the fallback start (a
        // background start Android refused): the service must then
        // post one minimal silent notification — the platform minimum.
        const val EXTRA_FOREGROUND = "app.netlify.ringiva.EXTRA_FOREGROUND"
        const val EXTRA_FOREGROUND_MINIMAL = "app.netlify.ringiva.EXTRA_FOREGROUND_MINIMAL"

        const val ACTION_START_CALL = "app.netlify.ringiva.action.START_CALL"
        const val ACTION_INCOMING_CALL = "app.netlify.ringiva.action.INCOMING_CALL"
        const val ACTION_ANSWER = "app.netlify.ringiva.action.ANSWER"
        const val ACTION_REJECT = "app.netlify.ringiva.action.REJECT"
        const val ACTION_HANGUP = "app.netlify.ringiva.action.HANGUP"
        const val ACTION_MUTE = "app.netlify.ringiva.action.MUTE"
        const val ACTION_SPEAKER = "app.netlify.ringiva.action.SPEAKER"

        /**
         * FIX (1.1.19): how the call service is started depends on the
         * Settings → Notifications switches. When the notification for
         * this call is ON (default), startForegroundService exactly as
         * before. When it is OFF, try a plain background startService
         * — allowed while the app is in the foreground or already has
         * a foreground service running (e.g. the keep-alive service) —
         * so no notification is posted at all. If Android refuses the
         * background start (IllegalStateException), fall back to a
         * foreground start and the service posts one minimal silent
         * notification (the platform minimum); the full-screen call
         * still arrives via the direct overlay launch.
         */
        private fun startCallService(context: Context, intent: Intent, wantForeground: Boolean) {
            if (wantForeground) {
                intent.putExtra(EXTRA_FOREGROUND, true)
                intent.putExtra(EXTRA_FOREGROUND_MINIMAL, false)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to start call service (foreground): ${e.message}", e)
                }
                return
            }
            intent.putExtra(EXTRA_FOREGROUND, false)
            intent.putExtra(EXTRA_FOREGROUND_MINIMAL, false)
            try {
                context.startService(intent)
            } catch (_: IllegalStateException) {
                Log.i(TAG, "Background call-service start refused; falling back to foreground with a minimal notification")
                intent.putExtra(EXTRA_FOREGROUND, true)
                intent.putExtra(EXTRA_FOREGROUND_MINIMAL, true)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to start call service (foreground fallback): ${e.message}", e)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start call service (background): ${e.message}", e)
            }
        }

        fun startServiceForOutgoingCall(context: Context, number: String, name: String) {
            val intent = Intent(context, VoipCallService::class.java).apply {
                action = ACTION_START_CALL
                putExtra("number", number)
                putExtra("name", name)
            }
            // FIX (1.1.19): foreground only when the active-call
            // notification is ON (default). When OFF the service runs
            // in the background with no notification at all.
            val wantForeground = try {
                app.netlify.ringiva.data.preferences.RingivaPreferences(context)
                    .notificationConfig.value.activeCall
            } catch (_: Throwable) {
                true
            }
            startCallService(context, intent, wantForeground)
        }

        fun startServiceForIncomingCall(
            context: Context,
            number: String,
            name: String,
            accountName: String,
            // DND silence (phone-like DND, rejectCalls=false): the
            // service must not ring, vibrate, wake or pop up for this
            // call — a silent notification only.
            silenced: Boolean = false
        ) {
            val intent = Intent(context, VoipCallService::class.java).apply {
                action = ACTION_INCOMING_CALL
                putExtra("number", number)
                putExtra("name", name)
                putExtra("accountName", accountName)
                putExtra("dnd_silenced", silenced)
            }
            // FIX (1.1.19): foreground only when this call's
            // notification is ON (default): the incoming-call switch
            // for a normal call, the silenced-call switch for a
            // DND-silenced one. When OFF the service runs in the
            // background with no notification at all; the full-screen
            // call still arrives via the direct overlay launch and
            // the Telecom report (both independent of notifications).
            val wantForeground = try {
                val cfg = app.netlify.ringiva.data.preferences.RingivaPreferences(context)
                    .notificationConfig.value
                if (silenced) cfg.silencedCall else cfg.incomingCall
            } catch (_: Throwable) {
                true
            }
            startCallService(context, intent, wantForeground)
        }
    }

    override fun onCreate() {
        super.onCreate()
        sipEngine = SipEngine.getInstance(this)
        ringtonePlayer = RingtonePlayer(this)
        silenceRingerHook = { ringtonePlayer.stopRinging() }
        audioRouteManager = AudioRouteManager(this)
        createNotificationChannels()

        // FIX (1.1.19): no startForeground here any more. Whether the
        // service runs in the foreground is decided by the start
        // helpers (EXTRA_FOREGROUND, from the Settings → Notifications
        // switches) and applied in onStartCommand, which follows
        // immediately — still well inside Android's 5 s foreground
        // timeout. Starting foreground here would post a notification
        // even when every switch is OFF.
        observeCallStates()
    }

    /** Fresh read of the Settings → Notifications switches. */
    private fun notificationConfig(): app.netlify.ringiva.data.NotificationConfig {
        return try {
            app.netlify.ringiva.data.preferences.RingivaPreferences(this)
                .notificationConfig.value
        } catch (_: Throwable) {
            app.netlify.ringiva.data.NotificationConfig()
        }
    }

    /**
     * FIX (1.1.19): drop the foreground notification when its switch is
     * OFF. Harmless no-op when the service is not in the foreground.
     * Used so a stale incoming notification (whose Decline action would
     * end the live call) can never linger once the call is connected
     * with the active-call notification off.
     */
    private fun dropForegroundNotification() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {}
    }

    /**
     * FIX (1.1.19): the platform-minimum foreground notification, used
     * only when Android refused a background service start while every
     * switch is OFF. Silent, low importance, no actions, no call
     * details — just enough to satisfy the foreground-service rule.
     */
    private fun buildMinimalServiceNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Ringiva")
            .setContentText("Call service running")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun safeStartForeground(notif: Notification, isPhoneCall: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // ALWAYS use FOREGROUND_SERVICE_TYPE_PHONE_CALL for VoipCallService
                // (FOREGROUND_SERVICE_TYPE_MICROPHONE triggers SecurityException on Android 14+ if not in foreground)
                val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                try {
                    startForeground(NOTIFICATION_ID_CALL, notif, fgsType)
                } catch (secEx: Throwable) {
                    Log.w(TAG, "startForeground with type $fgsType failed, falling back: ${secEx.message}")
                    try {
                        startForeground(NOTIFICATION_ID_CALL, notif)
                    } catch (fallbackEx: Throwable) {
                        Log.e(TAG, "Absolute startForeground failure", fallbackEx)
                    }
                }
            } else {
                startForeground(NOTIFICATION_ID_CALL, notif)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "safeStartForeground failed", e)
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val callChannel = NotificationChannel(
                CHANNEL_INCOMING_CALLS,
                "Ringiva Incoming Calls",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High priority full-screen alerts for incoming SIP VoIP calls"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(callChannel)

            val activeChannel = NotificationChannel(
                CHANNEL_ACTIVE_CALL,
                "Ringiva Active Call",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing active call controls and duration"
                setShowBadge(false)
            }
            nm.createNotificationChannel(activeChannel)

            val silentChannel = NotificationChannel(
                CHANNEL_SILENT_CALLS,
                "Ringiva Silenced Calls (DND)",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Quiet notifications for calls arriving while Do Not Disturb is on — no sound, no vibration, no pop-up"
                enableVibration(false)
                setSound(null, null)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(silentChannel)
        }
    }

    /**
     * ALWAYS-full-screen incoming call (user's final rule, 2026-12-02):
     * when a call arrives, the call screen must cover the whole display
     * in EVERY state — locked, idle, or while the user is inside
     * another app. No small banner/pop-up, ever.
     *
     * A full-screen intent alone cannot do this: when the phone is
     * unlocked and in use, Android shows it as a heads-up banner
     * instead of taking over the screen. So, when the user has granted
     * "Display over other apps", launch MainActivity directly from
     * this service — that permission is the OS's exemption from the
     * background-activity-start block. Without it, the notification's
     * full-screen intent is the fallback (full-screen when locked,
     * banner when in use) and the Reliable Incoming Calls center tells
     * the user to grant it. No-op when already launched for this call.
     */
    private fun launchFullScreenIncomingCall(callId: String) {
        if (fullScreenLaunchedForCallId == callId) return
        fullScreenLaunchedForCallId = callId
        if (!Settings.canDrawOverlays(this)) return
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_INCOMING_CALL, true)
            }
            startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "Direct full-screen launch failed: ${t.message}")
        }
    }

    /**
     * Play the sound the user picked in Settings → Ringtone (built-in,
     * phone default, custom file, or silent). The choice is resolved by
     * [app.netlify.ringiva.audio.resolveRingtoneUri]: Silent means no sound
     * (vibration only); a missing custom file or an unusable phone URI
     * falls back to the phone's default ringtone, so a call is never
     * left silent by a stale choice. Any failure at all also falls back
     * to the plain default ring.
     */
    private fun ringIncomingCallSound() {
        try {
            val prefs = app.netlify.ringiva.data.preferences.RingivaPreferences(applicationContext)
            val uri = app.netlify.ringiva.audio.resolveRingtoneUri(
                applicationContext, prefs.ringtoneConfig.value
            )
            if (uri != null) {
                // A broken custom/phone file must not leave the call
                // silent: fall back to the phone default ring. A muted
                // ring volume or silent mode is NOT retried — the
                // default would be silent too.
                val error = ringtonePlayer.startRinging(uri.toString())
                if (error == RingtonePlayer.PlayError.PLAYBACK_FAILED ||
                    error == RingtonePlayer.PlayError.NO_URI
                ) {
                    ringtonePlayer.startRinging()
                }
            } else ringtonePlayer.startVibrationOnly()
        } catch (_: Exception) {
            ringtonePlayer.startRinging()
        }
    }

    /**
     * DND silence mode (rejectCalls=false): how a silenced call alerts
     * follows the DND silence flags. Both on (default) = nothing at
     * all — no sound, no vibration. Ringtone silenced but vibration
     * allowed = vibration only. Vibration silenced but ringtone
     * allowed = ringtone without vibration. Any failure fails SILENT:
     * a DND call must never ring because of an error.
     */
    private fun ringDndSilencedSound() {
        try {
            val prefs = app.netlify.ringiva.data.preferences.RingivaPreferences(applicationContext)
            val dnd = prefs.dndConfig.value
            if (dnd.silenceRingtone && dnd.silenceVibration) return
            if (!dnd.silenceRingtone) {
                val uri = app.netlify.ringiva.audio.resolveRingtoneUri(
                    applicationContext, prefs.ringtoneConfig.value
                )
                if (uri != null) {
                    ringtonePlayer.startRinging(uri.toString(), withVibration = !dnd.silenceVibration)
                } else {
                    ringtonePlayer.startRinging(withVibration = !dnd.silenceVibration)
                }
            } else {
                ringtonePlayer.startVibrationOnly()
            }
        } catch (_: Exception) {
            // Fail silent.
        }
    }

    private fun observeCallStates() {
        serviceScope.launch {
            sipEngine.incomingCall.collectLatest { incoming ->
                if (incoming != null) {
                    hasCallStarted = true
                    if (incoming.isDndSilenced) {
                        // Phone-like DND: no ring (per the silence
                        // flags), no full-screen launch, no wake —
                        // a silent notification only. Answer/Decline
                        // stay available on the notification itself.
                        ringDndSilencedSound()
                        // FIX (1.1.19): post the silenced notification
                        // only when its switch is ON. The call still
                        // waits quietly (Missed if unanswered) with
                        // it OFF.
                        if (notificationConfig().silencedCall) {
                            val notif = buildSilentIncomingCallNotification(incoming.remoteName, incoming.remoteNumber)
                            safeStartForeground(notif, true)
                        } else {
                            dropForegroundNotification()
                        }
                    } else {
                        ringIncomingCallSound()
                        // FIX (1.1.19): post the incoming notification
                        // only when its switch is ON. Ringing and the
                        // full-screen launch run regardless of it.
                        if (notificationConfig().incomingCall) {
                            val notif = buildIncomingCallNotification(incoming.remoteName, incoming.remoteNumber)
                            safeStartForeground(notif, true)
                        } else {
                            dropForegroundNotification()
                        }
                        launchFullScreenIncomingCall(incoming.callId)
                    }
                } else {
                    ringtonePlayer.stopRinging()
                    fullScreenLaunchedForCallId = null
                    if (hasCallStarted && sipEngine.activeCall.value == null) {
                        finishService()
                    }
                }
            }
        }

        serviceScope.launch {
            sipEngine.activeCall.collectLatest { active ->
                if (active != null) {
                    hasCallStarted = true
                    ringtonePlayer.stopRinging()
                    // Once per call only (see audioStartedForCallId):
                    // the timer re-emits this flow every second, and
                    // startCallAudio() must not re-run on every tick.
                    if (active.state == CallState.CONNECTED && audioStartedForCallId != active.callId) {
                        audioStartedForCallId = active.callId
                        audioRouteManager.startCallAudio()
                    }
                    val notif = buildActiveCallNotification(
                        name = active.remoteName,
                        number = active.remoteNumber,
                        duration = active.durationSeconds,
                        isMuted = active.isMuted
                    )
                    // FIX (1.1.19): post the active-call notification
                    // only when its switch is ON. When OFF, drop any
                    // foreground notification — a stale incoming
                    // notification must not linger with a live Decline
                    // action that would end this call.
                    if (notificationConfig().activeCall) {
                        safeStartForeground(notif, true)
                    } else {
                        dropForegroundNotification()
                    }
                } else if (hasCallStarted && sipEngine.incomingCall.value == null) {
                    audioStartedForCallId = null
                    finishService()
                }
            }
        }
    }

    private fun finishService() {
        audioStartedForCallId = null
        fullScreenLaunchedForCallId = null
        audioRouteManager.stopCallAudio()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {}
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // FIX (1.1.19): enter the foreground (with a notification) only
        // when the start helpers said so — i.e. the relevant switch is
        // ON, or Android refused a background start (minimal
        // notification). With every switch OFF and a successful
        // background start, the service runs with no notification at
        // all. This runs here, not in onCreate, so the choice is known
        // before anything is posted — still well inside Android's 5 s
        // foreground timeout.
        if (intent?.getBooleanExtra(EXTRA_FOREGROUND, true) == true) {
            val minimal = intent.getBooleanExtra(EXTRA_FOREGROUND_MINIMAL, false)
            val initialNotif = if (minimal) {
                buildMinimalServiceNotification()
            } else {
                buildActiveCallNotification("Ringiva", "SIP Call Service", 0, false)
            }
            safeStartForeground(initialNotif, false)
        }
        when (intent?.action) {
            ACTION_START_CALL -> {
                hasCallStarted = true
                val number = intent.getStringExtra("number") ?: "Unknown"
                val name = intent.getStringExtra("name") ?: number
                // Never show a raw SIP URI as the title: an outgoing
                // call to a bare SIP address sanitises to its user part.
                val safeName = if (app.netlify.ringiva.data.SipUriUtils.looksLikeSipUri(name)) {
                    app.netlify.ringiva.data.SipUriUtils.formatDisplayNumber(number)
                } else {
                    name
                }
                // Pass the RAW number (not a "Calling ..." display
                // string) so the builder's sanitiser sees a real
                // number; the title comes from safeName either way.
                // FIX (1.1.19): post only when the active-call switch
                // is ON.
                if (notificationConfig().activeCall) {
                    val notif = buildActiveCallNotification(safeName, number, 0, false)
                    safeStartForeground(notif, true)
                } else {
                    dropForegroundNotification()
                }
            }
            ACTION_INCOMING_CALL -> {
                hasCallStarted = true
                val number = intent.getStringExtra("number") ?: ""
                val name = intent.getStringExtra("name") ?: ""
                // Same DND-silence branch as the incoming collector:
                // a silenced call gets the quiet notification and NO
                // full-screen launch.
                val silenced = intent.getBooleanExtra("dnd_silenced", false)
                // FIX (1.1.19): post only when this call's switch is
                // ON. The full-screen launch below runs regardless.
                val showNotif = if (silenced) {
                    notificationConfig().silencedCall
                } else {
                    notificationConfig().incomingCall
                }
                if (showNotif) {
                    val notif = if (silenced) {
                        buildSilentIncomingCallNotification(name, number)
                    } else {
                        buildIncomingCallNotification(name, number)
                    }
                    safeStartForeground(notif, true)
                } else {
                    dropForegroundNotification()
                }
                if (!silenced) {
                    // Same direct launch as the incoming collector (guarded
                    // by call id, so the two paths never double-launch).
                    // The session may not be set yet when the service is
                    // started; fall back to the number as the guard key.
                    launchFullScreenIncomingCall(
                        sipEngine.incomingCall.value?.callId ?: "number:$number"
                    )
                }
            }
            ACTION_ANSWER -> {
                sipEngine.answerIncomingCall()
                val launchIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("from_call_answer", true)
                    // Answered from the notification while the phone
                    // may be locked: let MainActivity show over the
                    // lock screen (same flag as the full-screen intent).
                    putExtra(MainActivity.EXTRA_INCOMING_CALL, true)
                }
                startActivity(launchIntent)
            }
            ACTION_REJECT -> {
                sipEngine.rejectIncomingCall()
                ringtonePlayer.stopRinging()
                finishService()
            }
            ACTION_HANGUP -> {
                sipEngine.endCall()
                finishService()
            }
            ACTION_MUTE -> {
                sipEngine.toggleMute()
            }
            ACTION_SPEAKER -> {
                sipEngine.toggleSpeaker()
            }
        }
        return START_NOT_STICKY
    }

    private fun buildIncomingCallNotification(name: String, number: String): Notification {
        val fullScreenIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // Lets MainActivity turn the screen on and show over the
            // lock screen — without this the activity stays behind the
            // keyguard and the user only gets a small notification.
            putExtra(MainActivity.EXTRA_INCOMING_CALL, true)
        }
        // Request code 10, distinct from the active-call notification's
        // open intent (code 0): same component + FLAG_UPDATE_CURRENT
        // would otherwise let the two PendingIntents overwrite each
        // other and drop this extra.
        val fullScreenPending = PendingIntent.getActivity(
            this, 10, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(this, VoipCallService::class.java).apply { action = ACTION_ANSWER }
        val answerPending = PendingIntent.getService(
            this, 1, answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rejectIntent = Intent(this, VoipCallService::class.java).apply { action = ACTION_REJECT }
        val rejectPending = PendingIntent.getService(
            this, 2, rejectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Fix 4 (notifications): never trust `name` blindly — it can
        // still carry a raw SIP URI (old sessions, intent extras).
        // Unsaved -> title is ONLY the formatted +91 number, body is
        // "Incoming VoIP call" (no duplicate number line); saved ->
        // title is the name, body is "Incoming call • +91 number".
        val (displayTitle, displayText) = incomingTitleAndText(name, number)

        return NotificationCompat.Builder(this, CHANNEL_INCOMING_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(displayTitle)
            .setContentText(displayText)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreenPending, true)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_call, "Answer", answerPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", rejectPending)
            .build()
    }

    /** Shared title/body for both incoming builders (loud + DND
     *  silent): the sanitised identity from Fix 4 — never a URI. */
    private fun incomingTitleAndText(name: String, number: String): Pair<String, String> {
        val display = app.netlify.ringiva.data.SipUriUtils.notificationDisplay(name, number)
        val title = display.title.ifBlank { display.number.ifBlank { "Incoming Call" } }
        val text = if (display.number.isNotBlank()) {
            "Incoming call • ${display.number}"
        } else {
            "Incoming VoIP call"
        }
        return title to text
    }

    /**
     * DND-silenced incoming call (phone-like DND, rejectCalls=false):
     * the SAME sanitised title/body as the loud incoming notification,
     * but on the low-importance silent channel, with NO full-screen
     * intent (tapping opens the app normally) and NO heads-up — the
     * call waits quietly in the shade. Answer/Decline actions stay,
     * so the user can still take the call. If unanswered it is
     * recorded as a Missed call by the engine, never "Rejected".
     */
    private fun buildSilentIncomingCallNotification(name: String, number: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 11, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(this, VoipCallService::class.java).apply { action = ACTION_ANSWER }
        val answerPending = PendingIntent.getService(
            this, 1, answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rejectIntent = Intent(this, VoipCallService::class.java).apply { action = ACTION_REJECT }
        val rejectPending = PendingIntent.getService(
            this, 2, rejectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val (displayTitle, displayText) = incomingTitleAndText(name, number)

        return NotificationCompat.Builder(this, CHANNEL_SILENT_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(displayTitle)
            .setContentText(displayText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_call, "Answer", answerPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", rejectPending)
            .build()
    }

    private fun buildActiveCallNotification(
        name: String,
        number: String,
        duration: Long,
        isMuted: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hangupIntent = Intent(this, VoipCallService::class.java).apply { action = ACTION_HANGUP }
        val hangupPending = PendingIntent.getService(
            this, 3, hangupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val mins = duration / 60
        val secs = duration % 60
        val durText = String.format("%02d:%02d", mins, secs)

        // Fix 4 (notifications): same rule as the incoming builder —
        // a raw SIP URI is never the title; unsaved callers show only
        // the formatted +91 number, saved callers show their name.
        val display = app.netlify.ringiva.data.SipUriUtils.notificationDisplay(name, number)
        val title = display.title.ifBlank { display.number.ifBlank { "Ongoing Call" } }

        return NotificationCompat.Builder(this, CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText("Ongoing Call • $durText ${if (isMuted) "(Muted)" else ""}")
            .setContentIntent(openPending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "End Call", hangupPending)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        silenceRingerHook = null
        ringtonePlayer.stopRinging()
        audioRouteManager.stopCallAudio()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
