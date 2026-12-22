package app.netlify.ringiva.service

/**
 * Pure registration-health policy for the keep-alive / re-register
 * repair loop (FIX 1.1.22).
 *
 * Kept in its own file with zero Android dependencies so the decision
 * is unit-testable on a plain JVM, like KeepAliveRestartPolicy.
 *
 * The problem it answers (diagnosis ringiva-v1121-DOZE-DIAGNOSIS.md):
 * after the phone idles in a pocket, the SIP registration / NAT
 * binding lapses and NOTHING repairs it — not opening the app
 * (MainActivity.onResume re-registered only the Telecom account),
 * not the keep-alive service, not the one-shot watchdog. The only
 * thing that repaired it was an outgoing call, because the outbound
 * UDP INVITE re-created the NAT binding. So the app must repair the
 * path itself, on a timer and on every foreground:
 *
 *  - on every foreground, re-register when the last onRegState is
 *    stale (older than STALE_AFTER_MS) or never happened in this
 *    process;
 *  - every HEARTBEAT_INTERVAL_MS a self-re-arming
 *    setAndAllowWhileIdle alarm re-registers and re-arms itself and
 *    the watchdog, so a second (or tenth) idle kill still gets a
 *    revival. 15 minutes is the Doze limit for setAndAllowWhileIdle
 *    alarms (1 per 15 min per app) — any shorter interval is silently
 *    deferred by the OS anyway.
 *
 * The battery-optimization whitelist is NOT a precondition here:
 * the user has it granted already (all green on the Reliable
 * Incoming Calls screen), and it did not stop the lapse — so the
 * repair loop must work on its own. The whitelist prompt is only
 * ever offered by the Reliable Incoming Center row when the
 * exemption is missing (its Fix button renders only when !isOk);
 * nothing here prompts for it.
 */
object RegistrationHealthPolicy {

    /**
     * A registration whose last onRegState event is older than this
     * is treated as stale: the server-side registration (180 s
     * expiry) and the router NAT binding (typically 30–180 s of
     * silence) can both have died, while the badge still says
     * "Registered" from the DB.
     */
    const val STALE_AFTER_MS = 180_000L // 3 minutes

    /**
     * Heartbeat cadence. Doze defers setAndAllowWhileIdle alarms to
     * at most one per 15 minutes per app, so this is both the
     * requested interval and the effective one.
     */
    const val HEARTBEAT_INTERVAL_MS = 900_000L // 15 minutes

    /**
     * A "Registering" event younger than this means a REGISTER is
     * already in flight — do not pile a second one on top of it.
     */
    const val IN_FLIGHT_GRACE_MS = 30_000L // 30 seconds

    /**
     * True when the last registration event is missing (never
     * registered in this process) or older than STALE_AFTER_MS.
     * A future timestamp (clock skew) is never stale.
     */
    fun isStale(lastRegEventMs: Long?, nowMs: Long): Boolean {
        if (lastRegEventMs == null) return true
        if (nowMs < lastRegEventMs) return false
        return nowMs - lastRegEventMs > STALE_AFTER_MS
    }

    /**
     * True when coming to the foreground should force a
     * re-registration: the registration is stale, unless a REGISTER
     * is already in flight (a recent "Registering" event).
     */
    fun shouldReRegisterOnForeground(
        lastRegEventMs: Long?,
        lastStatus: String?,
        nowMs: Long
    ): Boolean {
        // FIX (1.1.23, DialDuo 10a8b87): authentication failure is a
        // credential problem, not a network problem. Re-REGISTERing on
        // every foreground cannot fix it and can hammer the registrar /
        // trigger lockouts. The honest "Authentication Failed" badge
        // stays until the user corrects the account or explicitly
        // re-tests/saves it.
        if (isAuthenticationFailed(lastStatus)) return false
        if (lastStatus == "Registering" && lastRegEventMs != null &&
            nowMs - lastRegEventMs < IN_FLIGHT_GRACE_MS
        ) {
            return false
        }
        return isStale(lastRegEventMs, nowMs)
    }

    fun isAuthenticationFailed(status: String?): Boolean =
        status == "Authentication Failed"

    /**
     * Whether an automatic network/foreground recovery attempt is
     * appropriate for this registration state. Auth failure never
     * auto-recovers; a missing live engine delegate always does; a
     * healthy registration does not; an in-flight REGISTER only does
     * once it is stuck past the stale window; other errors do when
     * stale. This mirrors DialDuo's needsNetworkRecovery rule adapted
     * to Ringiva's status strings and existing stale policy.
     */
    fun needsNetworkRecovery(
        lastRegEventMs: Long?,
        lastStatus: String?,
        nowMs: Long,
        isLiveInEngine: Boolean = true
    ): Boolean {
        if (isAuthenticationFailed(lastStatus)) return false
        if (!isLiveInEngine) return true
        if (lastStatus == "Registered" && !isStale(lastRegEventMs, nowMs)) return false
        return shouldReRegisterOnForeground(lastRegEventMs, lastStatus, nowMs)
    }

    /** Ringiva status string for a native registration outcome. */
    fun statusForRegistration(isActive: Boolean, statusCode: Int): String = when {
        isActive || statusCode in 200..299 -> "Registered"
        statusCode in 100..199 -> "Registering"
        statusCode == 401 || statusCode == 403 -> "Authentication Failed"
        statusCode == 408 -> "Request Timeout"
        statusCode in 500..599 -> "Server Error ($statusCode)"
        statusCode >= 300 -> "Registration Failed ($statusCode)"
        else -> "Unregistered"
    }

    /**
     * True when a heartbeat re-register is due. The alarm itself is
     * the scheduler (it re-arms on every fire); this is the pure
     * decision the alarm handler and the tests share.
     */
    fun isHeartbeatDue(lastHeartbeatMs: Long?, nowMs: Long): Boolean {
        if (lastHeartbeatMs == null) return true
        if (nowMs < lastHeartbeatMs) return false
        return nowMs - lastHeartbeatMs >= HEARTBEAT_INTERVAL_MS
    }
}
