package com.example

import android.app.Application
import android.util.Log
import com.example.data.VoiphoneDatabase
import com.example.service.SipKeepAliveService
import com.example.sip.NetworkMonitoringManager
import com.example.sip.SipEngine
import com.example.sip.SipLogger
import com.example.telecom.TelecomManagerHelper

class VoiphoneApp : Application() {

    lateinit var database: VoiphoneDatabase
        private set

    override fun onCreate() {
        super.onCreate()

        // Install global uncaught exception guard to prevent silent force-stopping
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val errorMsg = "CRITICAL UNCAUGHT EXCEPTION on thread '${thread.name}' (id=${thread.id}): ${throwable.message}"
            Log.e("VoiphoneApp", errorMsg, throwable)
            SipLogger.log("VoiphoneApp", errorMsg, true)
            // Delegate to system handler if available to preserve standard Android debug behavior
            defaultHandler?.uncaughtException(thread, throwable)
        }

        try {
            System.loadLibrary("pjsua2")
            Log.i("VoiphoneApp", "Native pjsua2 library loaded successfully")
        } catch (e: Throwable) {
            Log.w("VoiphoneApp", "Native pjsua2 library load skipped or not available on this host: ${e.message}")
        }

        database = VoiphoneDatabase.getInstance(this)
        try {
            TelecomManagerHelper.registerPhoneAccount(this)
        } catch (t: Throwable) {
            Log.w("VoiphoneApp", "registerPhoneAccount caught: ${t.message}")
        }

        try {
            SipEngine.init(this)
        } catch (t: Throwable) {
            Log.e("VoiphoneApp", "SipEngine.init caught: ${t.message}", t)
        }

        // Keep the process alive in the background so an incoming SIP
        // call can reach the phone after the user leaves the app.
        // Best-effort: on Android 12+ a background start can be
        // refused by the OS; SipKeepAliveService.start() catches that
        // and the service starts on the next foreground launch.
        try {
            SipKeepAliveService.start(this)
        } catch (t: Throwable) {
            Log.w("VoiphoneApp", "SipKeepAliveService start caught: ${t.message}")
        }

        try {
            NetworkMonitoringManager.getInstance(this).startMonitoring()
        } catch (t: Throwable) {
            Log.w("VoiphoneApp", "NetworkMonitoringManager start caught: ${t.message}")
        }
    }
}
