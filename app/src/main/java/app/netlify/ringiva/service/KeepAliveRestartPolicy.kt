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

    /** What a service start (alarm, sticky restart, explicit start)
     *  must do, given the background-service switch (audit R-12). */
    enum class StartDecision {
        /** Switch ON: run in the foreground, arm the heartbeat. */
        RUN,

        /** Switch OFF: cancel BOTH alarms and stop at once — a pending
         *  watchdog/heartbeat must never resurrect a service the user
         *  turned off. */
        STOP_AND_CANCEL_ALARMS
    }

    fun startDecision(backgroundServiceEnabled: Boolean): StartDecision =
        if (backgroundServiceEnabled) StartDecision.RUN
        else StartDecision.STOP_AND_CANCEL_ALARMS

    /**
     * Whether onDestroy must cancel both alarms. Only when the switch
     * is OFF (the explicit stop): destroying the service while the
     * switch is ON must keep the alarms, because they are the revival
     * path if the process is killed next.
     */
    fun shouldCancelAlarmsOnDestroy(backgroundServiceEnabled: Boolean): Boolean =
        !backgroundServiceEnabled

    /**
     * FIX (1.1.25, audit M-29): the heartbeat no longer re-arms the
     * watchdog. The watchdog's only job is reviving a process killed
     * by a task removal, and it is armed there; re-arming it from a
     * heartbeat that proves the process is alive only spent Doze
     * alarm quota on a no-op. The heartbeat still re-arms itself, so
     * revival after an idle kill is unchanged.
     */
    const val HEARTBEAT_REARMS_WATCHDOG: Boolean = false
}

/**
 * Pure Reliable Incoming Center decisions (v1.1.25, audit M-14).
 * The screen itself is UI-owned; the honesty rules it must apply —
 * what counts as registered, what counts as ready — live here with
 * zero Android dependencies so they are JVM-testable. The Android
 * state snapshot and Fix intents live in ReliableIncomingChecks
 * (SipKeepAliveService.kt).
 */
object ReliableCenterPolicy {

    /** SIP row state from ALL accounts, not just the default/first:
     *  one registered enabled account means incoming calls can land;
     *  no account at all is its own state (Fix must route to Add
     *  Account, never no-op). */
    enum class SipState {
        NO_ACCOUNT,
        NO_ENABLED_ACCOUNT,
        REGISTERED,
        NOT_REGISTERED
    }

    fun sipState(
        accountStatuses: List<String?>,
        accountEnabled: List<Boolean>
    ): SipState {
        if (accountStatuses.isEmpty()) return SipState.NO_ACCOUNT
        val enabledStatuses = accountStatuses.filterIndexed { index, _ ->
            accountEnabled.getOrElse(index) { true }
        }
        if (enabledStatuses.isEmpty()) return SipState.NO_ENABLED_ACCOUNT
        return if (enabledStatuses.any { it == "Registered" }) {
            SipState.REGISTERED
        } else {
            SipState.NOT_REGISTERED
        }
    }

    /**
     * Battery-exemption honesty: an unknown reading (PowerManager
     * unavailable) is NOT "exempt". Null stays null so the row can
     * say it could not be checked instead of showing a fake Ready.
     */
    fun batteryExemptionKnown(reading: Boolean?): Boolean? = reading

    /** "All ready" only when every check is positively known good —
     *  an unknown (null) check blocks the all-ready claim. */
    fun allReady(checks: List<Boolean?>): Boolean =
        checks.isNotEmpty() && checks.all { it == true }
}
