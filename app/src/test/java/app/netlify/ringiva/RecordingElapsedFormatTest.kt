package app.netlify.ringiva

import app.netlify.ringiva.sip.formatRecordingElapsed
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The in-call Stop Rec button shows the live recording elapsed time as
 * mm:ss (v1.1.18). The formatter is a pure function, tested on the JVM.
 */
class RecordingElapsedFormatTest {

    @Test
    fun zeroIs00_00() {
        assertEquals("00:00", formatRecordingElapsed(0L))
    }

    @Test
    fun negativeClampsToZero() {
        assertEquals("00:00", formatRecordingElapsed(-5_000L))
    }

    @Test
    fun thirteenSeconds() {
        assertEquals("00:13", formatRecordingElapsed(13_000L))
    }

    @Test
    fun subSecondPartIsTruncated() {
        assertEquals("00:13", formatRecordingElapsed(13_999L))
    }

    @Test
    fun oneMinuteFiveSeconds() {
        assertEquals("01:05", formatRecordingElapsed(65_000L))
    }

    @Test
    fun tenMinutes() {
        assertEquals("10:00", formatRecordingElapsed(600_000L))
    }

    @Test
    fun overAnHourKeepsCountingMinutes() {
        assertEquals("61:00", formatRecordingElapsed(3_660_000L))
    }
}
