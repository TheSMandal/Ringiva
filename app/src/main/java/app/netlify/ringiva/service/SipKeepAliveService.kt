package app.netlify.ringiva.service

import android.app.AlarmManager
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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import app.netlify.ringiva.MainActivity
import app.netlify.ringiva.R
import app.netlify.ringiva.sip.SipWakeLockManager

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
        const val ACTION_KEEP_ALIVE = KeepAliveRestartPolicy.ACTION_KEEP_ALIVE

        /**
         * Heartbeat action (FIX 1.1.22): a self-re-arming alarm that
         * re-registers SIP every 15 minutes and re-arms itself and
         * the watchdog, so an idle kill after the first one still
         * gets a revival. Delivered to this service, like the
         * watchdog alarm.
         */
        const val ACTION_HEARTBEAT = "app.netlify.ringiva.action.HEARTBEAT"

        /**
         * Watchdog delay after the task is swiped away — see
         * KeepAliveRestartPolicy (pure, unit-tested). Kept as a
         * companion alias so callers read it off the service.
         */
        const val WATCHDOG_DELAY_MS = KeepAliveRestartPolicy.WATCHDOG_DELAY_MS
        private const val WATCHDOG_REQUEST_CODE = 1003
        private const val HEARTBEAT_REQUEST_CODE = 1004

        /**
         * Heartbeat cadence — see RegistrationHealthPolicy (pure,
         * unit-tested). 15 minutes is the Doze limit for
         * setAndAllowWhileIdle alarms (1 per 15 min per app); any
         * shorter interval is silently deferred by the OS anyway.
         */
        const val HEARTBEAT_INTERVAL_MS = RegistrationHealthPolicy.HEARTBEAT_INTERVAL_MS

        /**
         * Pure restart decision (FIX 1.1.20), delegated to the
         * unit-tested policy: the service may only restart itself
         * after a task removal when the user has NOT switched the
         * background service off in Settings → Notifications.
         */
        fun shouldRestartAfterTaskRemoved(backgroundServiceEnabled: Boolean): Boolean =
            KeepAliveRestartPolicy.shouldRestartAfterTaskRemoved(backgroundServiceEnabled)

        private fun isKeepAliveEnabled(context: Context): Boolean =
            try {
                app.netlify.ringiva.data.preferences.RingivaPreferences(context)
                    .notificationConfig.value.backgroundService
            } catch (_: Throwable) {
                true
            }

        private fun watchdogIntent(context: Context): PendingIntent {
            val intent = Intent(context, SipKeepAliveService::class.java).apply {
                action = ACTION_KEEP_ALIVE
            }
            return PendingIntent.getService(
                context, WATCHDOG_REQUEST_CODE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /**
         * One-shot watchdog: if the process was killed when the task
         * was removed, this alarm fires ~30 s later and the system
         * starts the process to deliver it — Application.onCreate
         * runs first (engine init + re-register), then the service
         * re-enters the foreground. Inexact
         * (setAndAllowWhileIdle) on purpose: it needs no
         * SCHEDULE_EXACT_ALARM permission and still fires in Doze.
         * A force-stop cancels alarms by OS rule — no code can
         * survive that; the watchdog covers the swipe-away kill,
         * not a force-stop.
         */
        private fun scheduleWatchdog(context: Context) {
            if (!isKeepAliveEnabled(context)) return
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + WATCHDOG_DELAY_MS,
                    watchdogIntent(context)
                )
                Log.i(TAG, "Keep-alive watchdog scheduled in ${WATCHDOG_DELAY_MS}ms")
            } catch (e: Throwable) {
                Log.w(TAG, "Keep-alive watchdog schedule failed: ${e.message}")
            }
        }

        private fun cancelWatchdog(context: Context) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return
                am.cancel(watchdogIntent(context))
            } catch (_: Throwable) {
            }
        }

        private fun heartbeatIntent(context: Context): PendingIntent {
            val intent = Intent(context, SipKeepAliveService::class.java).apply {
                action = ACTION_HEARTBEAT
            }
            return PendingIntent.getService(
                context, HEARTBEAT_REQUEST_CODE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /**
         * FIX (1.1.22): recurring heartbeat. A self-re-arming
         * setAndAllowWhileIdle alarm every 15 minutes (the Doze
         * limit — one such alarm per 15 min per app) that
         * re-registers SIP and re-arms itself and the watchdog, so
         * a second, third or tenth idle kill still gets a revival —
         * the v1.1.20 watchdog was one-shot and covered only the
         * first kill. Inexact on purpose, like the watchdog: it
         * needs no SCHEDULE_EXACT_ALARM permission (which on
         * Android 12+ needs the user to grant "Alarms & reminders"
         * in Settings) and still fires in Doze. Gated on the
         * Settings → Notifications background-service switch, like
         * everything else here: OFF means no heartbeat.
         */
        private fun scheduleHeartbeat(context: Context) {
            if (!isKeepAliveEnabled(context)) return
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + HEARTBEAT_INTERVAL_MS,
                    heartbeatIntent(context)
                )
                Log.i(TAG, "Keep-alive heartbeat scheduled in ${HEARTBEAT_INTERVAL_MS}ms")
            } catch (e: Throwable) {
                Log.w(TAG, "Keep-alive heartbeat schedule failed: ${e.message}")
            }
        }

        private fun cancelHeartbeat(context: Context) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return
                am.cancel(heartbeatIntent(context))
            } catch (_: Throwable) {
            }
        }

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
        // The service is alive: no watchdog restart is needed.
        cancelWatchdog(this)
        // FIX (1.1.22): arm the recurring heartbeat so an idle kill
        // after the first one still gets a revival, and hold the
        // partial CPU wake lock while the service runs (it only
        // helps together with the battery-optimization whitelist —
        // which the user has granted — because Doze ignores wake
        // locks for non-whitelisted apps; the lock is re-acquired on
        // every heartbeat, so its 1 h timeout never leaves the
        // service unprotected).
        try {
            wakeLockManager = SipWakeLockManager(this)
            wakeLockManager?.acquireCpuWakeLock()
        } catch (_: Throwable) {}
        scheduleHeartbeat(this)
        createChannel()
        startForegroundWithType(buildNotification())
    }

    /**
     * FIX (1.1.22): the CPU wake lock held while this service runs.
     * Created in onCreate, released in onDestroy. Null when
     * construction failed — the service still works, just without
     * the lock.
     */
    private var wakeLockManager: SipWakeLockManager? = null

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
        // FIX (1.1.22): heartbeat fire. The alarm is the repair
        // trigger that was missing while the phone idles: re-register
        // SIP (re-opens the NAT binding the way an outgoing call
        // does), renew the CPU wake lock, and re-arm both the
        // heartbeat and the watchdog so the loop never ends after a
        // single kill. START_STICKY: if the system kills the service
        // for memory, it restarts it (without the intent) and
        // onCreate re-enters the foreground, so SIP registration
        // survives.
        if (intent?.action == ACTION_HEARTBEAT) {
            try {
                if (isKeepAliveEnabled(this)) {
                    app.netlify.ringiva.sip.SipEngine.reRegisterAllAccounts()
                    try {
                        wakeLockManager?.acquireCpuWakeLock()
                    } catch (_: Throwable) {}
                    scheduleHeartbeat(this)
                    scheduleWatchdog(this)
                    Log.i(TAG, "Keep-alive heartbeat: re-registered, heartbeat + watchdog re-armed")
                } else {
                    // Switch was turned OFF since the alarm was set:
                    // stop the loop instead of reviving anything.
                    cancelHeartbeat(this)
                    Log.i(TAG, "Keep-alive heartbeat skipped: background service is off in Settings")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Keep-alive heartbeat failed: ${t.message}")
                // Still re-arm: one failed beat must not end the loop.
                try { scheduleHeartbeat(this) } catch (_: Throwable) {}
            }
        }
        return START_STICKY
    }

    /**
     * FIX (1.1.20): the swipe-away hole. Ringiva had no onTaskRemoved
     * at all, so on Vivo — where swiping the app from recents kills
     * the whole process, foreground service included — the SIP stack
     * died with the task and nothing ever revived it: no INVITE could
     * land until the user opened the app again (which re-ran
     * Application.onCreate → engine init → re-register). On task
     * removal, restart the service at once through the gated start()
     * and arm the watchdog alarm, so a killed process is started
     * again ~30 s later. Both paths respect the Settings →
     * Notifications background-service switch: OFF means no restart.
     * Deliberately NOT restarted in onDestroy — an explicit stop
     * (switch OFF) must stay stopped.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            if (shouldRestartAfterTaskRemoved(isKeepAliveEnabled(this))) {
                start(this)
                scheduleWatchdog(this)
                // FIX (1.1.22): also arm the heartbeat, so the revived
                // service keeps its recurring repair loop even if its
                // onCreate scheduling is ever missed.
                scheduleHeartbeat(this)
            } else {
                Log.i(TAG, "Keep-alive restart after task removal skipped: background service is off in Settings")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Keep-alive restart after task removal failed: ${t.message}")
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        // Explicit stop (the user turned the background-service
        // switch OFF): the repair loop must stop too — cancel the
        // heartbeat and release the wake lock. A process kill does
        // not run onDestroy, so a killed process keeps its pending
        // heartbeat/watchdog alarms, which is what revives it.
        try { cancelHeartbeat(this) } catch (_: Throwable) {}
        try { wakeLockManager?.releaseCpuWakeLock() } catch (_: Throwable) {}
        wakeLockManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
