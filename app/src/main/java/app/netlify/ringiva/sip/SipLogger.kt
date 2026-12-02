package app.netlify.ringiva.sip

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

object SipLogger {
    private const val MAX_LOGS = 500
    private val logBuffer = ConcurrentLinkedDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun log(tag: String, message: String, isError: Boolean = false) {
        val timestamp = timeFormat.format(Date())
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
    }

    fun getLogs(): List<String> = logBuffer.toList()

    fun clear() {
        logBuffer.clear()
    }
}
