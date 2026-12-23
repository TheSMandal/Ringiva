package app.netlify.ringiva.service

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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

        /** The Settings → Notifications background-service switch,
         *  read fresh. Defaults ON if prefs cannot be read. */
        fun isEnabled(context: Context): Boolean = isKeepAliveEnabled(context)

        private fun isKeepAliveEnabled(context: Context): Boolean =
            try {
                app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(context)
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
         * FIX (1.1.25, audit R-12): cancel BOTH revival alarms. The
         * background-service switch OFF path must call this (via
         * [stop]) — before, only the heartbeat was cancelled, so a
         * pending watchdog alarm resurrected the service the user had
         * just turned off, notification and all.
         */
        fun cancelAllAlarms(context: Context) {
            cancelWatchdog(context)
            cancelHeartbeat(context)
        }

        /**
         * The one OFF path: cancel both alarms, then stop the
         * service. Settings → Notifications and the Reliable Center
         * must use this instead of a bare stopService(), which left
         * the watchdog armed.
         */
        fun stop(context: Context) {
            cancelAllAlarms(context)
            try {
                context.stopService(Intent(context, SipKeepAliveService::class.java))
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
            val prefs = app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(context)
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
        // FIX (1.1.25, audit R-12): honour the OFF switch here too.
        // An alarm PendingIntent starts this service directly,
        // bypassing the gated start(), so a watchdog/heartbeat armed
        // before the user turned the switch OFF used to resurrect the
        // service (and its notification) forever. Now: cancel both
        // alarms and stop. The brief startForeground satisfies the
        // platform rule for a startForegroundService() start (which
        // must foreground within ~5 s even when stopping); it is
        // removed again immediately, so nothing lingers.
        if (KeepAliveRestartPolicy.startDecision(isKeepAliveEnabled(this)) ==
            KeepAliveRestartPolicy.StartDecision.STOP_AND_CANCEL_ALARMS
        ) {
            cancelAllAlarms(this)
            createChannel()
            startForegroundWithType(buildNotification())
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            stopSelf()
            Log.i(TAG, "Keep-alive service stopped at once: background service is off in Settings")
            return
        }
        // FIX (1.1.27): foreground FIRST. A startForegroundService()
        // start must foreground within ~5 s or Android kills the
        // process (ForegroundServiceDidNotStartInTimeException);
        // doing watchdog/wake-lock/heartbeat work before
        // startForeground widened that window for no reason. If
        // foregrounding fails, stop without arming anything.
        createChannel()
        if (!startForegroundWithType(buildNotification())) {
            stopSelf()
            return
        }
        isRunning = true
        // The service is alive: no watchdog restart is needed.
        cancelWatchdog(this)
        // FIX (1.1.22): arm the recurring heartbeat so an idle kill
        // after the first one still gets a revival, and hold the
        // partial CPU wake lock while the service runs (it only
        // helps together with the battery-optimization whitelist —
        // which the user has granted — because Doze ignores wake
        // locks for non-whitelisted apps; the lock is truly renewed
        // (released + re-acquired) on every heartbeat, so its 1 h
        // timeout never leaves the service unprotected — FIX 1.1.25,
        // audit M-31: acquire-while-held did not extend the expiry).
        try {
            wakeLockManager = SipWakeLockManager(this)
            wakeLockManager?.acquireCpuWakeLock()
        } catch (_: Throwable) {}
        scheduleHeartbeat(this)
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

    /** Returns true when the service actually foregrounded. */
    private fun startForegroundWithType(notif: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Same type as VoipCallService: PHONE_CALL, not
                // MICROPHONE — the microphone type throws a
                // SecurityException on Android 14+ when the service
                // was not started from the foreground.
                // FIX (1.1.25, audit M-32): no typeless retry. On
                // Android 14+ (targetSdk 36) a typeless startForeground
                // for a service whose manifest declares a type can
                // throw as well, and a service that never foregrounds
                // is killed by the system regardless — so fail
                // honestly and stop instead of crashing.
                startForeground(
                    NOTIFICATION_ID_KEEP_ALIVE, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                )
            } else {
                startForeground(NOTIFICATION_ID_KEEP_ALIVE, notif)
            }
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Keep-alive startForeground failed; stopping", e)
            try { stopSelf() } catch (_: Throwable) {}
            false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // FIX (1.1.25, audit R-12): every start — watchdog alarm,
        // heartbeat alarm, sticky restart — re-checks the switch.
        // OFF means cancel both alarms and stop, never revive.
        if (KeepAliveRestartPolicy.startDecision(isKeepAliveEnabled(this)) ==
            KeepAliveRestartPolicy.StartDecision.STOP_AND_CANCEL_ALARMS
        ) {
            cancelAllAlarms(this)
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            stopSelf(startId)
            Log.i(TAG, "Keep-alive start refused: background service is off in Settings")
            return START_NOT_STICKY
        }
        // FIX (1.1.22): heartbeat fire. The alarm is the repair
        // trigger that was missing while the phone idles: re-register
        // SIP (re-opens the NAT binding the way an outgoing call
        // does), renew the CPU wake lock, and re-arm the heartbeat so
        // the loop never ends after a single kill. FIX (1.1.25, audit
        // M-29): the heartbeat no longer re-arms the watchdog — the
        // watchdog is armed on task removal, its only real job;
        // re-arming it while provably alive only spent Doze alarm
        // quota. START_STICKY: if the system kills the service for
        // memory, it restarts it (without the intent) and onCreate
        // re-enters the foreground, so SIP registration survives.
        if (intent?.action == ACTION_HEARTBEAT) {
            try {
                app.netlify.ringiva.sip.SipEngine.reRegisterAllAccounts()
                try {
                    // FIX (1.1.25, audit M-31): true renewal. The old
                    // acquire-while-held was a no-op, so the 1 h lock
                    // still expired on schedule and left an hourly
                    // unprotected gap. Release + re-acquire restarts
                    // the timeout from now.
                    wakeLockManager?.releaseCpuWakeLock()
                    wakeLockManager?.acquireCpuWakeLock()
                } catch (_: Throwable) {}
                scheduleHeartbeat(this)
                Log.i(TAG, "Keep-alive heartbeat: re-registered, wake lock renewed, heartbeat re-armed")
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
        // switch OFF): the repair loop must stop too — FIX (1.1.25,
        // audit R-12) cancel BOTH alarms, not just the heartbeat, or
        // the watchdog resurrects the service. When the switch is ON
        // the alarms stay armed: they are the revival path if the
        // process is killed next. A process kill does not run
        // onDestroy, so a killed process keeps its pending alarms,
        // which is what revives it.
        try {
            if (KeepAliveRestartPolicy.shouldCancelAlarmsOnDestroy(isKeepAliveEnabled(this))) {
                cancelAllAlarms(this)
            }
        } catch (_: Throwable) {}
        try { wakeLockManager?.releaseCpuWakeLock() } catch (_: Throwable) {}
        wakeLockManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/**
 * Reliable Incoming Center state + Fix intents (v1.1.25, audit M-14).
 *
 * The screen file is UI-owned; this helper is the logic it must use
 * so its rows cannot lie:
 * - [snapshot] reads every value fresh on each call (no remembered
 *   stale state) and covers the checks the screen omitted: contacts,
 *   Bluetooth connect, notification channels actually enabled, and
 *   the background-service switch itself.
 * - Battery exemption is tri-state: PowerManager unavailable means
 *   UNKNOWN (null), never a fake "exempt" (see ReliableCenterPolicy).
 * - [openFix] wraps every Settings intent: a missing OEM screen
 *   falls back to the app-details page instead of crashing or
 *   silently doing nothing, and reports whether anything opened.
 */
object ReliableIncomingChecks {

    data class Snapshot(
        val hasNotificationPermission: Boolean,
        /** App-level notifications switch (system Settings). */
        val notificationsEnabled: Boolean,
        /** Each call channel exists and is not set to IMPORTANCE_NONE
         *  by the user. True pre-Android 8 (no channels). */
        val incomingChannelEnabled: Boolean,
        val activeChannelEnabled: Boolean,
        val silencedChannelEnabled: Boolean,
        val hasMicPermission: Boolean,
        val hasContactsPermission: Boolean,
        /** True below Android 12, where no runtime BT permission exists. */
        val hasBluetoothConnectPermission: Boolean,
        /** Settings → Notifications background-service switch. */
        val backgroundServiceEnabled: Boolean,
        val keepAliveRunning: Boolean,
        /** Null = could not be checked; never treat as exempt. */
        val batteryExemption: Boolean?,
        val fullScreenIntentAllowed: Boolean,
        val canDrawOverlays: Boolean
    ) {
        /** Every check positively known good (unknown blocks ready). */
        val allReady: Boolean
            get() = ReliableCenterPolicy.allReady(
                listOf(
                    hasNotificationPermission,
                    notificationsEnabled,
                    incomingChannelEnabled,
                    activeChannelEnabled,
                    silencedChannelEnabled,
                    hasMicPermission,
                    hasContactsPermission,
                    hasBluetoothConnectPermission,
                    backgroundServiceEnabled,
                    keepAliveRunning,
                    batteryExemption,
                    fullScreenIntentAllowed,
                    canDrawOverlays
                )
            )
    }

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED

    private fun channelEnabled(context: Context, channelId: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return false
        val channel = nm.getNotificationChannel(channelId) ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Fresh reading of every Reliable Center check. Call on resume
     *  and after every Fix; never remember() the result across a
     *  trip to system Settings. */
    fun snapshot(context: Context): Snapshot {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return Snapshot(
            hasNotificationPermission =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    granted(context, Manifest.permission.POST_NOTIFICATIONS),
            notificationsEnabled = nm?.areNotificationsEnabled() == true,
            incomingChannelEnabled = channelEnabled(
                context, VoipCallService.CHANNEL_INCOMING_CALLS
            ),
            activeChannelEnabled = channelEnabled(
                context, VoipCallService.CHANNEL_ACTIVE_CALL
            ),
            silencedChannelEnabled = channelEnabled(
                context, VoipCallService.CHANNEL_SILENT_CALLS
            ),
            hasMicPermission = granted(context, Manifest.permission.RECORD_AUDIO),
            hasContactsPermission = granted(context, Manifest.permission.READ_CONTACTS),
            hasBluetoothConnectPermission =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    granted(context, Manifest.permission.BLUETOOTH_CONNECT),
            backgroundServiceEnabled = SipKeepAliveService.isEnabled(context),
            keepAliveRunning = SipKeepAliveService.isRunning,
            batteryExemption = ReliableCenterPolicy.batteryExemptionKnown(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    pm?.isIgnoringBatteryOptimizations(context.packageName)
                } else {
                    true
                }
            ),
            fullScreenIntentAllowed =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                    nm?.canUseFullScreenIntent() == true,
            canDrawOverlays = Settings.canDrawOverlays(context)
        )
    }

    /** The system screens a Fix button may open. */
    enum class FixTarget {
        NOTIFICATION_SETTINGS,
        BATTERY_EXEMPTION,
        FULL_SCREEN_INTENT,
        OVERLAY_PERMISSION,
        APP_DETAILS
    }

    fun fixIntent(context: Context, target: FixTarget): Intent = when (target) {
        FixTarget.NOTIFICATION_SETTINGS ->
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        FixTarget.BATTERY_EXEMPTION ->
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        FixTarget.FULL_SCREEN_INTENT ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
            } else {
                fixIntent(context, FixTarget.NOTIFICATION_SETTINGS)
            }
        FixTarget.OVERLAY_PERMISSION ->
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        FixTarget.APP_DETAILS ->
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
    }

    /**
     * Opens a Fix screen, wrapped: if the OEM lacks that exact
     * settings screen, falls back to the app-details page. Returns
     * true only when a screen actually opened, so the UI can say so
     * honestly instead of a Fix tap appearing to do nothing.
     */
    fun openFix(context: Context, target: FixTarget): Boolean {
        try {
            context.startActivity(fixIntent(context, target))
            return true
        } catch (_: Throwable) {
        }
        if (target == FixTarget.APP_DETAILS) return false
        return try {
            context.startActivity(fixIntent(context, FixTarget.APP_DETAILS))
            true
        } catch (_: Throwable) {
            false
        }
    }
}
