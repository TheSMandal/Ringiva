package app.netlify.ringiva

import app.netlify.ringiva.data.CrashReportStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v1.1.27 crash-report store: rotation keeps the previous crash,
 * the 64 KB cap holds, redaction is applied to the stack, and the
 * share text labels latest/previous clearly. Pure file/string
 * work — no Android framework.
 */
class CrashReportStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun report(marker: String): String =
        CrashReportStore.buildReport(
            timestamp = "2026-12-24 04:47:40",
            threadName = "main",
            threadId = 2L,
            stackTrace = "java.lang.RuntimeException: $marker\n" +
                "\tat sip:+919775663225@example.com",
            logTail = listOf("04:47:40.000 [E/Test] $marker"),
            // Stand-in for SipLogger.redact: proves the stack is
            // passed through the redactor, nothing more.
            redact = { it.replace("+919775663225", "***25") }
        )

    @Test
    fun buildReportRedactsStackAndCapsSize() {
        val built = report("boom")
        assertTrue(built.contains("Ringiva crash report"))
        assertTrue(built.contains("Time: 2026-12-24 04:47:40"))
        assertTrue(built.contains("***25"))
        assertFalse(built.contains("+919775663225"))
        assertTrue(built.contains("--- Recent log (redacted) ---"))

        val huge = CrashReportStore.buildReport(
            timestamp = "2026-12-24 04:47:40",
            threadName = "main",
            threadId = 2L,
            stackTrace = "x".repeat(200_000),
            logTail = emptyList(),
            redact = { it }
        )
        assertEquals(CrashReportStore.MAX_REPORT_CHARS, huge.length)
    }

    @Test
    fun rotationKeepsLatestAndPrevious() {
        val dir = File(tempFolder.root, CrashReportStore.DIR_NAME)

        assertTrue(CrashReportStore.rotateAndWrite(dir, report("first")))
        var reports = CrashReportStore.readReports(dir)
        assertEquals(1, reports.size)
        assertEquals("Latest crash", reports[0].label)
        assertTrue(reports[0].text.contains("first"))

        assertTrue(CrashReportStore.rotateAndWrite(dir, report("second")))
        reports = CrashReportStore.readReports(dir)
        assertEquals(2, reports.size)
        assertEquals("Latest crash", reports[0].label)
        assertTrue(reports[0].text.contains("second"))
        assertEquals("Previous crash", reports[1].label)
        assertTrue(reports[1].text.contains("first"))

        // A third crash replaces the previous, never the latest.
        assertTrue(CrashReportStore.rotateAndWrite(dir, report("third")))
        reports = CrashReportStore.readReports(dir)
        assertEquals(2, reports.size)
        assertTrue(reports[0].text.contains("third"))
        assertTrue(reports[1].text.contains("second"))
    }

    @Test
    fun shareTextLabelsBothReportsLatestFirst() {
        val dir = File(tempFolder.root, CrashReportStore.DIR_NAME)
        CrashReportStore.rotateAndWrite(dir, report("older"))
        CrashReportStore.rotateAndWrite(dir, report("newer"))

        val share = CrashReportStore.shareText(
            CrashReportStore.readReports(dir)
        )
        assertTrue(share.startsWith("=== Latest crash ==="))
        assertTrue(share.contains("=== Previous crash ==="))
        assertTrue(share.indexOf("newer") < share.indexOf("older"))
    }

    @Test
    fun noReportsIsHonestlyEmpty() {
        val dir = File(tempFolder.root, "does-not-exist")
        assertTrue(CrashReportStore.readReports(dir).isEmpty())
        assertEquals("", CrashReportStore.shareText(emptyList()))

        // An empty file is not a report either.
        val emptyDir = tempFolder.newFolder("crash")
        File(emptyDir, CrashReportStore.LATEST_FILE).writeText("")
        assertTrue(CrashReportStore.readReports(emptyDir).isEmpty())
    }

    @Test
    fun writeCapsOversizedReport() {
        val dir = File(tempFolder.root, CrashReportStore.DIR_NAME)
        CrashReportStore.rotateAndWrite(dir, "y".repeat(200_000))
        val stored = File(dir, CrashReportStore.LATEST_FILE).readText()
        assertEquals(CrashReportStore.MAX_REPORT_CHARS, stored.length)
    }
}
