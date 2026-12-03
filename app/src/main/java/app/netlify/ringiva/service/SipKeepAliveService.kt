package app.netlify.ringiva.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import app.netlify.ringiva.MainActivity
import app.netlify.ringiva.R

/**
 * Persistent foreground service that keeps the Ringiva process — and
 * with it the PJSIP stack and SIP registrations — alive while the app
 * is in the background or closed, so an incoming SIP call can still
 * arrive. Without this, Android may kill the process after the user
 * leaves the app, and an incoming INVITE then has nowhere to land:
 * the phone simply never rings.
 *
 * Started once from RingivaApp.onCreate (every app launch) and from
 * BootReceiver after a reboot. START_STICKY lets the system restart
 * it if it is killed for memory; a user force-stop still needs the
 * next app launch (an OS rule, not something the app can bypass).
 *
 * The notification is IMPORTANCE_LOW and ongoing: it only says the
 * app is ready for incoming calls. It is the price of a reliable
 * background softphone — Android 8+ requires a foreground service
 * with a visible notification to keep a process alive.
 *
 * No call logic lives here: ringing/answering is VoipCallService's
 * job, and the Telecom path is VoipConnectionService's. This service
 * only holds the process open.
 */
class SipKeepAliveService : Service() {

    companion object {
        private const val TAG = "SipKeepAliveService"
        const val CHANNEL_KEEP_ALIVE = "voiphone_keep_alive"
        const val NOTIFICATION_ID_KEEP_ALIVE = 1002
        const val ACTION_KEEP_ALIVE = "app.netlify.ringiva.action.KEEP_ALIVE"

        /**
         * True while this service is alive in this process. Read by
         * the Reliable Incoming Calls center — a real state, not a
         * guess. (It only describes this process: if the OS kills
         * the process, no screen of the app can run to show it.)
         */
        @Volatile
        var isRunning = false
            private set

        /**
         * Best-effort start. On Android 12+ a start from the
         * background (e.g. at boot) can be refused by the OS with
         * ForegroundServiceStartNotAllowedException; that is caught
         * here and the service starts on the next app launch
         * instead. The SIP engine is still (re-)registered by the
         * caller, so calls work until the process is reclaimed.
         *
         * FIX (1.1.19): gated by the Settings → Notifications
         * "Background service notification" switch (default ON). When
         * the user turns it OFF the service is not started at all —
         * no notification, no service — so incoming calls may not
         * arrive while the app is closed (the switch's subtitle says
         * so). The Reliable Incoming Center Fix action flips the
         * switch back ON before calling start().
         */
        fun start(context: Context) {
            val prefs = app.netlify.ringiva.data.preferences.RingivaPreferences(context)
            if (!prefs.notificationConfig.value.backgroundService) {
                Log.i(TAG, "Keep-alive service start skipped: background service notification is off in Settings")
                return
            }
            val intent = Intent(context, SipKeepAliveService::class.java).apply {
                action = ACTION_KEEP_ALIVE
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Keep-alive service start refused/failed: ${e.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createChannel()
        startForegroundWithType(buildNotification())
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_KEEP_ALIVE,
                "Ringiva background service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Ringiva ready to receive incoming calls while the app is closed"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Ringiva is ready for calls")
            .setContentText("Listening for incoming calls in the background")
            .setContentIntent(openPending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun startForegroundWithType(notif: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Same type as VoipCallService: PHONE_CALL, not
                // MICROPHONE — the microphone type throws a
                // SecurityException on Android 14+ when the service
                // was not started from the foreground.
                try {
                    startForeground(
                        NOTIFICATION_ID_KEEP_ALIVE, notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                    )
                } catch (secEx: Throwable) {
                    Log.w(TAG, "startForeground with phoneCall type failed, falling back: ${secEx.message}")
                    startForeground(NOTIFICATION_ID_KEEP_ALIVE, notif)
                }
            } else {
                startForeground(NOTIFICATION_ID_KEEP_ALIVE, notif)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Keep-alive startForeground failed", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // START_STICKY: if the system kills the service for memory, it
        // restarts it (without the intent) and onCreate re-enters the
        // foreground, so SIP registration survives.
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
