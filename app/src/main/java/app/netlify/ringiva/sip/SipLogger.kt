package app.netlify.ringiva.sip

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

object SipLogger {
    private const val MAX_LOGS = 500
    private val logBuffer = ConcurrentLinkedDeque<String>()

    // FIX (1.1.23, DialDuo 9788df8): SimpleDateFormat is not thread-safe
    // and log() is called from the PJSIP thread, main thread and IO
    // coroutines concurrently — one formatter per thread.
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    fun log(tag: String, message: String, isError: Boolean = false) {
        // Logging must never throw into a PJSIP callback or call path.
        try {
            val timestamp = timeFormat.get()!!.format(Date())
            val level = if (isError) "E" else "D"
            val entry = "$timestamp [$level/$tag] $message"

            if (isError) {
                Log.e(tag, message)
            } else {
                Log.d(tag, message)
            }

            logBuffer.addLast(entry)
            while (logBuffer.size > MAX_LOGS) {
                logBuffer.pollFirst()
            }
        } catch (_: Throwable) {
            // Never let diagnostics break calling.
        }
    }

    fun getLogs(): List<String> = logBuffer.toList()

    fun clear() {
        logBuffer.clear()
    }
}
