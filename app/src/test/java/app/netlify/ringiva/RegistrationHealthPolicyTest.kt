package app.netlify.ringiva

import app.netlify.ringiva.service.RegistrationHealthPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.22): incoming calls died after the phone idled in a
 * pocket — and even in the foreground — because the SIP
 * registration / NAT binding lapsed and NOTHING repaired it: not
 * opening the app (onResume re-registered only the Telecom
 * account), not the keep-alive service, not the one-shot watchdog.
 * Only an outgoing call repaired it (its outbound UDP INVITE
 * re-created the NAT binding). The fix repairs the path itself:
 * re-register on every foreground when stale, plus a recurring
 * 15-minute heartbeat that re-registers and re-arms itself and
 * the watchdog. These are pure-logic tests of that decision: the
 * Android alarm/service lifecycle itself is verified by CI
 * compile + on-phone proof, not by this gate — stated plainly.
 */
class RegistrationHealthPolicyTest {

    private val now = 1_000_000_000L

    // ---- isStale ----

    @Test
    fun testNeverRegisteredIsStale() {
        // No onRegState ever seen in this process: always repair.
        assertTrue(RegistrationHealthPolicy.isStale(null, now))
    }

    @Test
    fun testFreshRegistrationIsNotStale() {
        assertFalse(RegistrationHealthPolicy.isStale(now, now))
        assertFalse(RegistrationHealthPolicy.isStale(now - 60_000L, now))
        assertFalse(RegistrationHealthPolicy.isStale(now - 179_000L, now))
    }

    @Test
    fun testRegistrationOlderThanThreeMinutesIsStale() {
        // The server registration expires after 180 s and the NAT
        // binding typically dies within 30–180 s of silence.
        assertTrue(RegistrationHealthPolicy.isStale(now - 180_001L, now))
        assertTrue(RegistrationHealthPolicy.isStale(now - 3_600_000L, now))
    }

    @Test
    fun testFutureTimestampIsNeverStale() {
        // Clock skew must not trigger a repair storm.
        assertFalse(RegistrationHealthPolicy.isStale(now + 60_000L, now))
    }

    // ---- shouldReRegisterOnForeground ----

    @Test
    fun testForegroundRepairsStaleRegistration() {
        assertTrue(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 600_000L, "Registered", now
            )
        )
    }

    @Test
    fun testForegroundRepairsNeverRegistered() {
        assertTrue(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(null, null, now)
        )
    }

    @Test
    fun testForegroundLeavesFreshRegistrationAlone() {
        // PJSIP's own 90 s refresh is running; do not pile on.
        assertFalse(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 30_000L, "Registered", now
            )
        )
    }

    @Test
    fun testForegroundDoesNotPileOntoInFlightRegister() {
        // A REGISTER went out 10 s ago and is still unanswered:
        // wait for it instead of sending a second one.
        assertFalse(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 10_000L, "Registering", now
            )
        )
    }

    @Test
    fun testForegroundRepairsLongUnansweredRegistering() {
        // "Registering" for over 3 minutes with no answer is not
        // in flight any more — it is a dead attempt; repair it.
        assertTrue(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 200_000L, "Registering", now
            )
        )
    }

    @Test
    fun testForegroundRepairsFailedRegistration() {
        // A recent failure is still fresh, so no repair yet…
        assertFalse(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 30_000L, "Request Timeout", now
            )
        )
        // …but the same failure 10 minutes old must be repaired.
        assertTrue(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 600_000L, "Request Timeout", now
            )
        )
    }

    // ---- isHeartbeatDue ----

    @Test
    fun testHeartbeatDueWhenNeverFired() {
        assertTrue(RegistrationHealthPolicy.isHeartbeatDue(null, now))
    }

    @Test
    fun testHeartbeatNotDueWithinFifteenMinutes() {
        assertFalse(RegistrationHealthPolicy.isHeartbeatDue(now - 14 * 60_000L, now))
    }

    @Test
    fun testHeartbeatDueAtFifteenMinutes() {
        assertTrue(RegistrationHealthPolicy.isHeartbeatDue(now - 15 * 60_000L, now))
        assertTrue(RegistrationHealthPolicy.isHeartbeatDue(now - 60 * 60_000L, now))
    }

    @Test
    fun testHeartbeatFutureTimestampIsNotDue() {
        assertFalse(RegistrationHealthPolicy.isHeartbeatDue(now + 60_000L, now))
    }

    // ---- constants ----

    @Test
    fun testHeartbeatIntervalIsTheDozeLimit() {
        // Doze allows setAndAllowWhileIdle alarms at most once per
        // 15 minutes per app; a shorter interval would be silently
        // deferred by the OS, a longer one leaves the NAT binding
        // dead longer than it has to be.
        assertEquals(15 * 60 * 1000L, RegistrationHealthPolicy.HEARTBEAT_INTERVAL_MS)
    }

    @Test
    fun testStaleThresholdMatchesRegistrationExpiry() {
        // PJSIP registers with a 180 s expiry (SipEngine regConfig);
        // the staleness threshold must not be longer than that, or
        // the server can drop the registration before we repair it.
        assertEquals(180_000L, RegistrationHealthPolicy.STALE_AFTER_MS)
    }

    // ---- FIX 1.1.23: auth-failed honesty ----

    @Test
    fun testAuthenticationFailedNeverAutoRetries() {
        assertFalse(
            RegistrationHealthPolicy.shouldReRegisterOnForeground(
                now - 3_600_000L, "Authentication Failed", now
            )
        )
        assertFalse(
            RegistrationHealthPolicy.needsNetworkRecovery(
                now - 3_600_000L, "Authentication Failed", now, isLiveInEngine = true
            )
        )
        assertFalse(
            RegistrationHealthPolicy.needsNetworkRecovery(
                null, "Authentication Failed", now, isLiveInEngine = false
            )
        )
    }

    @Test
    fun testNeedsNetworkRecoveryMatrix() {
        assertTrue(
            RegistrationHealthPolicy.needsNetworkRecovery(
                now, "Registered", now, isLiveInEngine = false
            )
        )
        assertFalse(
            RegistrationHealthPolicy.needsNetworkRecovery(
                now - 30_000L, "Registered", now, isLiveInEngine = true
            )
        )
        assertTrue(
            RegistrationHealthPolicy.needsNetworkRecovery(
                now - 600_000L, "Registered", now, isLiveInEngine = true
            )
        )
        assertFalse(
            RegistrationHealthPolicy.needsNetworkRecovery(
                now - 10_000L, "Registering", now, isLiveInEngine = true
            )
        )
        assertTrue(
            RegistrationHealthPolicy.needsNetworkRecovery(
                now - 600_000L, "Request Timeout", now, isLiveInEngine = true
            )
        )
    }

    @Test
    fun testStatusForRegistration() {
        assertEquals("Registered", RegistrationHealthPolicy.statusForRegistration(true, 0))
        assertEquals("Registered", RegistrationHealthPolicy.statusForRegistration(false, 200))
        assertEquals("Registering", RegistrationHealthPolicy.statusForRegistration(false, 100))
        assertEquals(
            "Authentication Failed",
            RegistrationHealthPolicy.statusForRegistration(false, 401)
        )
        assertEquals(
            "Authentication Failed",
            RegistrationHealthPolicy.statusForRegistration(false, 403)
        )
        assertEquals("Request Timeout", RegistrationHealthPolicy.statusForRegistration(false, 408))
        assertEquals("Server Error (503)", RegistrationHealthPolicy.statusForRegistration(false, 503))
        assertEquals(
            "Registration Failed (404)",
            RegistrationHealthPolicy.statusForRegistration(false, 404)
        )
        assertEquals("Unregistered", RegistrationHealthPolicy.statusForRegistration(false, 0))
    }
}
