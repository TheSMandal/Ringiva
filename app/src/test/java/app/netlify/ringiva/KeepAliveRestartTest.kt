package app.netlify.ringiva

import app.netlify.ringiva.service.KeepAliveRestartPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.20): incoming calls did not arrive when the app was closed or
 * swiped away. Cause proven from code: the PJSIP endpoint lives only in
 * the app process (SipEngine singleton), the keep-alive foreground
 * service is the only thing holding that process open, and Ringiva had
 * NO onTaskRemoved handler at all — on Vivo, swiping the app kills the
 * whole process (foreground service included) and nothing ever revived
 * it until the user opened the app again. The fix restarts the service
 * in onTaskRemoved and arms a one-shot watchdog alarm (~30 s) that
 * starts the process again if it was killed. Pure-logic tests of the
 * restart decision: the service lifecycle itself is verified by CI
 * compile + on-phone proof, not by this gate — stated plainly.
 */
class KeepAliveRestartTest {

    @Test
    fun testRestartAllowedWhenSwitchOn() {
        // Default state (background service switch ON): the service
        // must restart itself after the task is swiped away.
        assertTrue(KeepAliveRestartPolicy.shouldRestartAfterTaskRemoved(true))
    }

    @Test
    fun testRestartRefusedWhenSwitchOff() {
        // The user turned the background service OFF in Settings →
        // Notifications: no restart, no watchdog alarm — the explicit
        // choice must be respected, exactly like start().
        assertFalse(KeepAliveRestartPolicy.shouldRestartAfterTaskRemoved(false))
    }

    @Test
    fun testWatchdogDelayIsSane() {
        // Long enough for a task-removal kill to have happened, short
        // enough that a call minutes later still lands. Must stay a
        // one-shot delay, not a repeating poll.
        val delay = KeepAliveRestartPolicy.WATCHDOG_DELAY_MS
        assertTrue("watchdog delay must be at least 10s, was $delay", delay >= 10_000L)
        assertTrue("watchdog delay must be at most 2 minutes, was $delay", delay <= 120_000L)
    }

    @Test
    fun testKeepAliveActionName() {
        // The watchdog alarm and the service start must agree on the
        // action, or the alarm would deliver an intent the service
        // does not recognise as its own.
        assertEquals(
            "app.netlify.ringiva.action.KEEP_ALIVE",
            KeepAliveRestartPolicy.ACTION_KEEP_ALIVE
        )
    }
}
