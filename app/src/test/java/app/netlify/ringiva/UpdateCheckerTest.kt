package app.netlify.ringiva

import app.netlify.ringiva.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * In-app updater (1.1.18): version compare + changelog excerpt are
 * pure functions, tested on the JVM. The network fetch itself is not
 * run here (no device, no network in the gate) — CI compile proves it
 * builds, and the phone proves the popup end to end.
 */
class UpdateCheckerTest {

    // ---- isNewerVersion ----

    @Test
    fun newerPatchTriggersUpdate() {
        assertTrue(UpdateChecker.isNewerVersion("v1.1.19", "1.1.18"))
    }

    @Test
    fun sameVersionDoesNotTrigger() {
        assertFalse(UpdateChecker.isNewerVersion("v1.1.18", "1.1.18"))
    }

    @Test
    fun olderReleaseDoesNotTrigger() {
        assertFalse(UpdateChecker.isNewerVersion("v1.1.17", "1.1.18"))
    }

    @Test
    fun newerMinorBeatsHigherPatch() {
        assertTrue(UpdateChecker.isNewerVersion("v1.2.0", "1.1.18"))
    }

    @Test
    fun missingPatchPartCountsAsZero() {
        assertTrue(UpdateChecker.isNewerVersion("v1.2", "1.1.18"))
        assertFalse(UpdateChecker.isNewerVersion("v1.1", "1.1.18"))
    }

    @Test
    fun unparseableTagNeverTriggers() {
        assertFalse(UpdateChecker.isNewerVersion("", "1.1.18"))
        assertFalse(UpdateChecker.isNewerVersion("latest", "1.1.18"))
        assertFalse(UpdateChecker.isNewerVersion("v1.1.x", "1.1.18"))
    }

    @Test
    fun tagWithoutVPrefixWorks() {
        assertTrue(UpdateChecker.isNewerVersion("1.1.19", "1.1.18"))
    }

    // ---- excerptChangelog ----

    @Test
    fun headersAndBoldAreStripped() {
        val body = "## Ringiva 1.1.19 — Call screen fixes\n\n**The top pill is gone.**\n- Timer under Stop Rec\n"
        val out = UpdateChecker.excerptChangelog(body)
        assertFalse(out.contains("#"))
        assertFalse(out.contains("**"))
        assertTrue(out.contains("Ringiva 1.1.19"))
        assertTrue(out.contains("The top pill is gone."))
    }

    @Test
    fun onlyFirstFiveLinesKept() {
        val body = (1..8).joinToString("\n") { "- line $it" }
        val out = UpdateChecker.excerptChangelog(body)
        assertEquals(5, out.lines().size)
        assertFalse(out.contains("line 6"))
    }

    @Test
    fun emptyBodyGivesEmptyExcerpt() {
        assertEquals("", UpdateChecker.excerptChangelog(""))
        assertEquals("", UpdateChecker.excerptChangelog("   \n\n  "))
    }

    @Test
    fun longBodyIsTruncated() {
        val body = "word ".repeat(200)
        val out = UpdateChecker.excerptChangelog(body)
        assertTrue(out.length <= 401)
        assertTrue(out.endsWith("…"))
    }
}
