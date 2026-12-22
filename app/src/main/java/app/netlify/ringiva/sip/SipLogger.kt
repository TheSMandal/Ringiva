package app.netlify.ringiva.sip

import android.util.Log
import app.netlify.ringiva.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * In-memory SIP diagnostic log.
 *
 * FIX (1.1.25, audit M-28): release builds no longer write debug
 * logs to logcat (callers log numbers, names and SIP URIs), and every
 * message — logcat, in-memory buffer, and therefore the persisted
 * crash report — is redacted first: phone-number digit runs, SIP URI
 * user parts and email local parts are masked. Errors still reach
 * logcat in release (redacted), so a real failure stays diagnosable
 * without leaking who was called.
 */
object SipLogger {
    private const val MAX_LOGS = 500
    private val logBuffer = ConcurrentLinkedDeque<String>()

    // FIX (1.1.23, DialDuo 9788df8): SimpleDateFormat is not thread-safe
    // and log() is called from the PJSIP thread, main thread and IO
    // coroutines concurrently — one formatter per thread.
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    // sip:+919775663225@host / sips:alice@host -> sip:***@host
    private val sipUriRegex = Regex("""(?i)\b(sips?):[^@\s<>"']+@""")

    // someone@example.com -> ***@example.com
    private val emailRegex = Regex("""\b[^@\s<>"']+@(?=[A-Za-z0-9.-]+\.[A-Za-z]{2,})""")

    // Digit runs of 7+ (with optional leading + and separators) are
    // phone numbers: keep only the last two digits.
    private val numberRegex = Regex("""\+?\d[\d\s\-()]{5,}\d""")

    /**
     * Masks personal identifiers in a log message. Pure string work,
     * safe to call from any thread; never throws.
     */
    fun redact(message: String): String {
        return try {
            var out = sipUriRegex.replace(message) { "${it.groupValues[1]}:***@" }
            out = emailRegex.replace(out, "***@")
            out = numberRegex.replace(out) { match ->
                val digits = match.value.filter { it.isDigit() }
                if (digits.length >= 7) "***${digits.takeLast(2)}" else match.value
            }
            out
        } catch (_: Throwable) {
            message
        }
    }

    fun log(tag: String, message: String, isError: Boolean = false) {
        // Logging must never throw into a PJSIP callback or call path.
        try {
            val safeMessage = redact(message)
            val timestamp = timeFormat.get()!!.format(Date())
            val level = if (isError) "E" else "D"
            val entry = "$timestamp [$level/$tag] $safeMessage"

            if (isError) {
                Log.e(tag, safeMessage)
            } else if (BuildConfig.DEBUG) {
                // Debug builds keep the full (redacted) trail; release
                // logcat stays free of call details (M-28).
                Log.d(tag, safeMessage)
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
