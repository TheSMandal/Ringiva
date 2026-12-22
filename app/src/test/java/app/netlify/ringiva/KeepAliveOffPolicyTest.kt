package app.netlify.ringiva

import app.netlify.ringiva.service.KeepAliveRestartPolicy
import app.netlify.ringiva.service.ReliableCenterPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit R-12 / M-29 / M-14 (v1.1.25): background-service OFF policy
 * and Reliable Center honesty rules — pure JVM, no Android.
 */
class KeepAliveOffPolicyTest {

    @Test
    fun offSwitchStopsAndCancelsBothAlarms() {
        assertEquals(
            KeepAliveRestartPolicy.StartDecision.STOP_AND_CANCEL_ALARMS,
            KeepAliveRestartPolicy.startDecision(backgroundServiceEnabled = false)
        )
        assertTrue(
            KeepAliveRestartPolicy.shouldCancelAlarmsOnDestroy(
                backgroundServiceEnabled = false
            )
        )
        assertFalse(
            KeepAliveRestartPolicy.shouldRestartAfterTaskRemoved(
                backgroundServiceEnabled = false
            )
        )
    }

    @Test
    fun onSwitchRunsAndKeepsRevivalAlarms() {
        assertEquals(
            KeepAliveRestartPolicy.StartDecision.RUN,
            KeepAliveRestartPolicy.startDecision(backgroundServiceEnabled = true)
        )
        // Destroy while ON keeps the alarms: they are the revival
        // path if the process is killed next.
        assertFalse(
            KeepAliveRestartPolicy.shouldCancelAlarmsOnDestroy(
                backgroundServiceEnabled = true
            )
        )
        assertTrue(
            KeepAliveRestartPolicy.shouldRestartAfterTaskRemoved(
                backgroundServiceEnabled = true
            )
        )
    }

    @Test
    fun heartbeatDoesNotRearmWatchdog() {
        // M-29: watchdog is armed on task removal only.
        assertFalse(KeepAliveRestartPolicy.HEARTBEAT_REARMS_WATCHDOG)
    }

    // ---- Reliable Center (M-14) ----

    @Test
    fun sipStateNoAccountIsItsOwnState() {
        assertEquals(
            ReliableCenterPolicy.SipState.NO_ACCOUNT,
            ReliableCenterPolicy.sipState(emptyList(), emptyList())
        )
    }

    @Test
    fun sipStateUsesAllAccountsNotJustFirst() {
        // First account failed, second registered: incoming can land.
        assertEquals(
            ReliableCenterPolicy.SipState.REGISTERED,
            ReliableCenterPolicy.sipState(
                listOf("Registration Failed (403)", "Registered"),
                listOf(true, true)
            )
        )
        assertEquals(
            ReliableCenterPolicy.SipState.NOT_REGISTERED,
            ReliableCenterPolicy.sipState(
                listOf("Registering", "Unregistered"),
                listOf(true, true)
            )
        )
    }

    @Test
    fun sipStateIgnoresDisabledAccounts() {
        // A registered but disabled account cannot receive calls.
        assertEquals(
            ReliableCenterPolicy.SipState.NO_ENABLED_ACCOUNT,
            ReliableCenterPolicy.sipState(listOf("Registered"), listOf(false))
        )
        assertEquals(
            ReliableCenterPolicy.SipState.NOT_REGISTERED,
            ReliableCenterPolicy.sipState(
                listOf("Registered", "Unregistered"),
                listOf(false, true)
            )
        )
    }

    @Test
    fun unknownBatteryExemptionIsNotFakeOk() {
        assertNull(ReliableCenterPolicy.batteryExemptionKnown(null))
        assertEquals(true, ReliableCenterPolicy.batteryExemptionKnown(true))
        assertEquals(false, ReliableCenterPolicy.batteryExemptionKnown(false))
    }

    @Test
    fun allReadyRequiresEveryCheckKnownGood() {
        assertTrue(ReliableCenterPolicy.allReady(listOf(true, true)))
        assertFalse(ReliableCenterPolicy.allReady(listOf(true, false)))
        assertFalse(ReliableCenterPolicy.allReady(listOf(true, null)))
        assertFalse(ReliableCenterPolicy.allReady(emptyList()))
    }
}
