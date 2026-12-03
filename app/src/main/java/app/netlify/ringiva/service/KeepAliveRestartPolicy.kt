package app.netlify.ringiva.service

/**
 * Pure restart policy for the keep-alive service (FIX 1.1.20).
 *
 * Kept in its own file with zero Android dependencies so the decision
 * is unit-testable on a plain JVM: the service lifecycle itself is
 * verified by CI compile + on-phone proof, but the rule that decides
 * whether a swipe-away restart may happen is pure logic and must never
 * regress silently.
 *
 * The rule: the service may restart itself after the task is swiped
 * away ONLY when the user has not switched the background service off
 * in Settings → Notifications. When the switch is OFF, no restart, no
 * watchdog alarm — the explicit choice.
 */
object KeepAliveRestartPolicy {

    /** Intent action shared by the service start and the watchdog alarm. */
    const val ACTION_KEEP_ALIVE = "app.netlify.ringiva.action.KEEP_ALIVE"

    /**
     * Watchdog delay after the task is swiped away: if the system
     * killed the process on task removal, the alarm fires this long
     * later and starts the process again so the SIP stack can
     * re-register. 30 s is long enough for a task-removal kill to have
     * happened, short enough that an incoming call minutes later still
     * lands.
     */
    const val WATCHDOG_DELAY_MS = 30_000L

    fun shouldRestartAfterTaskRemoved(backgroundServiceEnabled: Boolean): Boolean =
        backgroundServiceEnabled
}
