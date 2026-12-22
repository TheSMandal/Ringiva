package app.netlify.ringiva.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.netlify.ringiva.sip.NetworkMonitoringManager
import app.netlify.ringiva.sip.SipEngine
import app.netlify.ringiva.service.SipKeepAliveService
import app.netlify.ringiva.telecom.TelecomManagerHelper

/**
 * M4: after a reboot the app process may never have run, so PJSIP is
 * down and incoming calls are missed until the user reopens Ringiva.
 * On BOOT_COMPLETED, re-run the existing start-up path: the Telecom
 * phone account registration, the SipEngine init (which loads and
 * registers enabled accounts), a re-register of any accounts already
 * loaded, and network monitoring. No engine logic is duplicated here —
 * every step calls the existing RingivaApp / SipEngine /
 * TelecomManagerHelper path. (Application.onCreate normally runs
 * before this receiver in the same process start, so init() is
 * typically a no-op here; the receiver is the belt-and-braces path
 * that guarantees the engine is up after boot.)
 *
 * FIX (1.1.25, audit M-30): the same revival now also runs on
 * MY_PACKAGE_REPLACED (the app was just updated — before, keep-alive
 * and the engine stayed dead after an update until the app was
 * opened, so incoming calls were missed) and on QUICKBOOT_POWERON
 * (HTC-style quick boot, which does not send BOOT_COMPLETED).
 * Direct-boot (before first unlock) is deliberately not handled:
 * accounts/passwords live in credential-encrypted storage, so the
 * engine cannot register before unlock; BOOT_COMPLETED after unlock
 * is the earliest honest revival point.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        /** HTC quick-boot broadcast; no platform constant exists. */
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"

        /** True for every broadcast that must revive the engine. */
        fun isRevivalAction(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                action == ACTION_QUICKBOOT_POWERON
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (!isRevivalAction(intent?.action)) return
        val appContext = context.applicationContext
        try {
            TelecomManagerHelper.registerPhoneAccount(appContext)
        } catch (t: Throwable) {
            Log.w("BootReceiver", "registerPhoneAccount caught: ${t.message}")
        }
        try {
            // getInstance() inits the engine when it is not up yet;
            // reRegisterAllAccounts() re-registers loaded accounts.
            SipEngine.getInstance(appContext)
            SipEngine.reRegisterAllAccounts()
        } catch (t: Throwable) {
            Log.w("BootReceiver", "SipEngine boot init caught: ${t.message}")
        }
        try {
            NetworkMonitoringManager.getInstance(appContext).startMonitoring()
        } catch (t: Throwable) {
            Log.w("BootReceiver", "NetworkMonitoringManager start caught: ${t.message}")
        }
        try {
            // Hold the process open after boot/update so the
            // re-registered accounts keep receiving incoming calls.
            // Best-effort: on Android 12+ the OS can refuse a
            // foreground-service start from the background; the
            // engine is still re-registered above, and the service
            // starts on the next app launch. The gated start() also
            // honours the background-service OFF switch.
            SipKeepAliveService.start(appContext)
        } catch (t: Throwable) {
            Log.w("BootReceiver", "SipKeepAliveService start caught: ${t.message}")
        }
    }
}
