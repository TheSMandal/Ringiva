package app.netlify.ringiva

import android.app.Application
import android.util.Log
import app.netlify.ringiva.data.RingivaDatabase
import app.netlify.ringiva.service.SipKeepAliveService
import app.netlify.ringiva.sip.NetworkMonitoringManager
import app.netlify.ringiva.sip.SipEngine
import app.netlify.ringiva.sip.SipLogger
import app.netlify.ringiva.telecom.TelecomManagerHelper

class RingivaApp : Application() {

    lateinit var database: RingivaDatabase
        private set

    override fun onCreate() {
        super.onCreate()

        // Install global uncaught exception guard to prevent silent force-stopping
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val errorMsg = "CRITICAL UNCAUGHT EXCEPTION on thread '${thread.name}' (id=${thread.id}): ${throwable.message}"
            Log.e("RingivaApp", errorMsg, throwable)
            SipLogger.log("RingivaApp", errorMsg, true)
            // Delegate to system handler if available to preserve standard Android debug behavior
            defaultHandler?.uncaughtException(thread, throwable)
        }

        try {
            System.loadLibrary("pjsua2")
            Log.i("RingivaApp", "Native pjsua2 library loaded successfully")
        } catch (e: Throwable) {
            Log.w("RingivaApp", "Native pjsua2 library load skipped or not available on this host: ${e.message}")
        }

        database = RingivaDatabase.getInstance(this)
        try {
            TelecomManagerHelper.registerPhoneAccount(this)
        } catch (t: Throwable) {
            Log.w("RingivaApp", "registerPhoneAccount caught: ${t.message}")
        }

        try {
            SipEngine.init(this)
        } catch (t: Throwable) {
            Log.e("RingivaApp", "SipEngine.init caught: ${t.message}", t)
        }

        // Keep the process alive in the background so an incoming SIP
        // call can reach the phone after the user leaves the app.
        // Best-effort: on Android 12+ a background start can be
        // refused by the OS; SipKeepAliveService.start() catches that
        // and the service starts on the next foreground launch.
        try {
            SipKeepAliveService.start(this)
        } catch (t: Throwable) {
            Log.w("RingivaApp", "SipKeepAliveService start caught: ${t.message}")
        }

        try {
            NetworkMonitoringManager.getInstance(this).startMonitoring()
        } catch (t: Throwable) {
            Log.w("RingivaApp", "NetworkMonitoringManager start caught: ${t.message}")
        }
    }
}
