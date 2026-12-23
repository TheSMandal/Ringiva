package app.netlify.ringiva.data

import java.io.File

/**
 * On-device crash reports (v1.1.27): the uncaught-exception handler
 * in RingivaApp writes here, the SIP Diagnostics screen reads and
 * shares from here. App-private storage only — nothing is uploaded
 * anywhere; sharing happens only when the user taps Share and picks
 * a destination in the Android share sheet.
 *
 * Two reports are kept: the latest crash and the one before it
 * (rotated last -> previous on each new crash), so a second crash
 * no longer destroys the evidence of the first. Each report is
 * capped at ~64 KB exactly as before.
 *
 * Honest limit: this only ever contains crashes the JVM uncaught
 * handler saw. A native (PJSIP/.so) crash kills the process without
 * running any Kotlin code, so it writes nothing — the UI must never
 * claim otherwise.
 *
 * Pure file/string work (no Android framework) so rotation, capping
 * and share-text labelling are unit-tested directly.
 */
object CrashReportStore {

    const val DIR_NAME = "crash"
    const val LATEST_FILE = "last_crash.txt"
    const val PREVIOUS_FILE = "previous_crash.txt"
    const val MAX_REPORT_CHARS = 64 * 1024

    /** One saved report as the UI shows/shares it. */
    data class Report(
        /** "Latest crash" or "Previous crash". */
        val label: String,
        val text: String,
        val lastModifiedMs: Long
    )

    fun dir(filesDir: File): File = File(filesDir, DIR_NAME)

    /**
     * Builds the report text. [redact] is SipLogger.redact in the
     * app: the stack trace is redacted exactly as in v1.1.25/26,
     * and the log tail lines were already redacted when they were
     * logged. Redaction is never weakened here — the header (time,
     * thread) is the only unredacted part, as before.
     */
    fun buildReport(
        timestamp: String,
        threadName: String,
        threadId: Long,
        stackTrace: String,
        logTail: List<String>,
        redact: (String) -> String
    ): String {
        val report = buildString {
            append("Ringiva crash report\n")
            append("Time: ").append(timestamp).append('\n')
            append("Thread: ").append(threadName)
                .append(" (id=").append(threadId).append(")\n\n")
            append(redact(stackTrace))
            append("\n--- Recent log (redacted) ---\n")
            logTail.takeLast(100).forEach { line ->
                append(line).append('\n')
            }
        }
        // Cap at ~64 KB so a pathological stack/log cannot grow
        // the file without bound (unchanged from v1.1.25).
        return report.take(MAX_REPORT_CHARS)
    }

    /**
     * Rotates latest -> previous, then writes [report] as the new
     * latest. A failed rotation never blocks writing the new
     * report — the newest crash is the most valuable evidence.
     * Returns true when the new latest report was written.
     */
    fun rotateAndWrite(dir: File, report: String): Boolean {
        return try {
            dir.mkdirs()
            val latest = File(dir, LATEST_FILE)
            val previous = File(dir, PREVIOUS_FILE)
            if (latest.isFile && latest.length() > 0L) {
                try {
                    if (previous.exists()) previous.delete()
                    if (!latest.renameTo(previous)) {
                        // Rename can fail across filesystems; the
                        // crash dir is one directory, so this is a
                        // belt-and-braces copy fallback.
                        latest.copyTo(previous, overwrite = true)
                        latest.delete()
                    }
                } catch (_: Throwable) {
                    // Keeping the previous crash is best-effort;
                    // writing the new one below is not.
                }
            }
            latest.writeText(report.take(MAX_REPORT_CHARS))
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Saved reports, latest first. Empty when no crash was saved. */
    fun readReports(dir: File): List<Report> {
        val reports = mutableListOf<Report>()
        readOne(File(dir, LATEST_FILE), "Latest crash")?.let { reports.add(it) }
        readOne(File(dir, PREVIOUS_FILE), "Previous crash")?.let { reports.add(it) }
        return reports
    }

    private fun readOne(file: File, label: String): Report? {
        return try {
            if (!file.isFile || file.length() == 0L) return null
            // Bounded read: the writer caps at 64 KB, but never
            // trust a file on disk to still respect that. Loop —
            // a single Reader.read may return a partial chunk.
            val text = file.bufferedReader().use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(8192)
                while (out.length < MAX_REPORT_CHARS) {
                    val count = reader.read(
                        buffer, 0,
                        minOf(buffer.size, MAX_REPORT_CHARS - out.length)
                    )
                    if (count < 0) break
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
            if (text.isBlank()) null
            else Report(label, text, file.lastModified())
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Share-sheet text: every saved report, each under its own
     * clear heading, latest first. Empty string when there is
     * nothing to share (the UI disables Share then).
     */
    fun shareText(reports: List<Report>): String {
        if (reports.isEmpty()) return ""
        return reports.joinToString(separator = "\n\n") { report ->
            "=== ${report.label} ===\n${report.text.trimEnd()}"
        }
    }
}
