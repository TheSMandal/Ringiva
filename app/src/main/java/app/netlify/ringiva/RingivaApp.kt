package app.netlify.ringiva

import android.app.Application
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
            // FIX (1.1.25, audit M-28): persist the crash privately
            // before delegating. The in-memory log buffer dies with
            // the process and the phone has no bug-report option, so
            // before this a crash left no evidence at all. One file,
            // app-private storage, redacted log tail, overwritten by
            // the next crash — never uploaded anywhere.
            persistCrashReport(thread, throwable)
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

    /**
     * Writes the last crash to filesDir/crash/last_crash.txt
     * (app-private, M-28): timestamp, thread, redacted stack trace
     * and the redacted SipLogger tail. Bounded size; any failure is
     * swallowed — crash handling must never crash.
     */
    private fun persistCrashReport(thread: Thread, throwable: Throwable) {
        try {
            val dir = File(filesDir, "crash").apply { mkdirs() }
            val stack = StringWriter().also { writer ->
                throwable.printStackTrace(PrintWriter(writer))
            }.toString()
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(Date())
            val report = buildString {
                append("Ringiva crash report\n")
                append("Time: ").append(timestamp).append('\n')
                append("Thread: ").append(thread.name)
                    .append(" (id=").append(thread.id).append(")\n\n")
                append(SipLogger.redact(stack))
                append("\n--- Recent log (redacted) ---\n")
                SipLogger.getLogs().takeLast(100).forEach { line ->
                    append(line).append('\n')
                }
            }
            // Cap at ~64 KB so a pathological stack/log cannot grow
            // the file without bound.
            File(dir, "last_crash.txt").writeText(report.take(64 * 1024))
        } catch (_: Throwable) {
            // Never let crash persistence break crash handling.
        }
    }
}
