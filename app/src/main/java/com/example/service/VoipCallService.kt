package com.example.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.AudioRouteManager
import com.example.audio.RingtonePlayer
import com.example.sip.CallState
import com.example.sip.SipEngine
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

    companion object {
        private const val TAG = "VoipCallService"
        const val CHANNEL_INCOMING_CALLS = "voiphone_incoming_calls"
        const val CHANNEL_ACTIVE_CALL = "voiphone_active_call"
        const val NOTIFICATION_ID_CALL = 1001

        const val ACTION_START_CALL = "com.example.action.START_CALL"
        const val ACTION_INCOMING_CALL = "com.example.action.INCOMING_CALL"
        const val ACTION_ANSWER = "com.example.action.ANSWER"
        const val ACTION_REJECT = "com.example.action.REJECT"
        const val ACTION_HANGUP = "com.example.action.HANGUP"
        const val ACTION_MUTE = "com.example.action.MUTE"
        const val ACTION_SPEAKER = "com.example.action.SPEAKER"

        fun startServiceForOutgoingCall(context: Context, number: String, name: String) {
            val intent = Intent(context, VoipCallService::class.java).apply {
                action = ACTION_START_CALL
                putExtra("number", number)
                putExtra("name", name)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start service for outgoing call: ${e.message}", e)
            }
        }

        fun startServiceForIncomingCall(context: Context, number: String, name: String, accountName: String) {
            val intent = Intent(context, VoipCallService::class.java).apply {
                action = ACTION_INCOMING_CALL
                putExtra("number", number)
                putExtra("name", name)
                putExtra("accountName", accountName)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start service for incoming call: ${e.message}", e)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        sipEngine = SipEngine.getInstance(this)
        ringtonePlayer = RingtonePlayer(this)
        audioRouteManager = AudioRouteManager(this)
        createNotificationChannels()

        // Critical: call startForeground immediately in onCreate() to satisfy Android's 5s FGS timeout
        val initialNotif = buildActiveCallNotification("Voiphone", "SIP Call Service", 0, false)
        safeStartForeground(initialNotif, false)

        observeCallStates()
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
                "Voiphone Incoming Calls",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High priority full-screen alerts for incoming SIP VoIP calls"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(callChannel)

            val activeChannel = NotificationChannel(
                CHANNEL_ACTIVE_CALL,
                "Voiphone Active Call",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing active call controls and duration"
                setShowBadge(false)
            }
            nm.createNotificationChannel(activeChannel)
        }
    }

    private fun observeCallStates() {
        serviceScope.launch {
            sipEngine.incomingCall.collectLatest { incoming ->
                if (incoming != null) {
                    hasCallStarted = true
                    ringtonePlayer.startRinging()
                    val notif = buildIncomingCallNotification(incoming.remoteName, incoming.remoteNumber)
                    safeStartForeground(notif, true)
                } else {
                    ringtonePlayer.stopRinging()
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
                    if (active.state == CallState.CONNECTED) {
                        audioRouteManager.startCallAudio()
                    }
                    val notif = buildActiveCallNotification(
                        name = active.remoteName,
                        number = active.remoteNumber,
                        duration = active.durationSeconds,
                        isMuted = active.isMuted
                    )
                    safeStartForeground(notif, true)
                } else if (hasCallStarted && sipEngine.incomingCall.value == null) {
                    finishService()
                }
            }
        }
    }

    private fun finishService() {
        audioRouteManager.stopCallAudio()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {}
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> {
                hasCallStarted = true
                val number = intent.getStringExtra("number") ?: "Unknown"
                val name = intent.getStringExtra("name") ?: number
                val notif = buildActiveCallNotification(name, "Calling $number...", 0, false)
                safeStartForeground(notif, true)
            }
            ACTION_INCOMING_CALL -> {
                hasCallStarted = true
                val number = intent.getStringExtra("number") ?: "Unknown"
                val name = intent.getStringExtra("name") ?: "VoIP Caller"
                val notif = buildIncomingCallNotification(name, number)
                safeStartForeground(notif, true)
            }
            ACTION_ANSWER -> {
                sipEngine.answerIncomingCall()
                val launchIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("from_call_answer", true)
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
        }
        val fullScreenPending = PendingIntent.getActivity(
            this, 0, fullScreenIntent,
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

        val formattedNumber = com.example.data.SipUriUtils.formatDisplayNumber(number)
        val displayTitle = name.ifBlank { formattedNumber.ifBlank { "Incoming Call" } }
        val displayText = if (displayTitle != formattedNumber && formattedNumber.isNotBlank()) {
            "Incoming call • $formattedNumber"
        } else {
            "Incoming VoIP call"
        }

        return NotificationCompat.Builder(this, CHANNEL_INCOMING_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(displayTitle)
            .setContentText(displayText)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(fullScreenPending, true)
            .setOngoing(true)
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

        return NotificationCompat.Builder(this, CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(name.ifBlank { number })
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
        ringtonePlayer.stopRinging()
        audioRouteManager.stopCallAudio()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
