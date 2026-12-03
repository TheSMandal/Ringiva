package app.netlify.ringiva.sip

/**
 * Formats a recording elapsed time as mm:ss for the in-call Stop Rec
 * button (e.g. 13 s of recording shows "00:13"). Pure function with no
 * Android / PJSIP dependency, so it is unit-testable on the JVM.
 */
fun formatRecordingElapsed(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs.coerceAtLeast(0L) / 1000L)
    return String.format("%02d:%02d", totalSeconds / 60, totalSeconds % 60)
}
