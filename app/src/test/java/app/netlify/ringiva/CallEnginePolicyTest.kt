package app.netlify.ringiva

import app.netlify.ringiva.sip.AudioFocusAction
import app.netlify.ringiva.sip.AudioFocusPolicy
import app.netlify.ringiva.sip.CallBusyPolicy
import app.netlify.ringiva.sip.DndRingAction
import app.netlify.ringiva.sip.DndRingPolicy
import app.netlify.ringiva.sip.DtmfBuffer
import app.netlify.ringiva.sip.DtmfPolicy
import app.netlify.ringiva.sip.HoldReconcilePolicy
import app.netlify.ringiva.sip.IncomingCallLivenessPolicy
import app.netlify.ringiva.sip.OutgoingAccountChoice
import app.netlify.ringiva.sip.OutgoingAccountPolicy
import app.netlify.ringiva.sip.RecordingGatePolicy
import app.netlify.ringiva.sip.TurnServerPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.25): pure call-engine policies from the full audit —
 * busy guard (R-04), DTMF buffer (M-21), DND ring decision (M-11),
 * recording gate (R-03), hold reconciliation (M-20), TURN validation
 * (M-18), outgoing account choice (M-22), audio focus (m-11).
 * Audible/on-phone behaviour is proven only by real calls.
 */
class CallEnginePolicyTest {

    // ---- R-04 busy guard ----

    @Test
    fun secondIncomingDuringActiveCallIsBusyRejected() {
        assertTrue(CallBusyPolicy.shouldBusyRejectIncoming("1", null, "2"))
    }

    @Test
    fun secondIncomingWhileRingingIsBusyRejected() {
        assertTrue(CallBusyPolicy.shouldBusyRejectIncoming(null, "1", "2"))
    }

    @Test
    fun firstIncomingIsNotRejected() {
        assertFalse(CallBusyPolicy.shouldBusyRejectIncoming(null, null, "1"))
        // The ringing call itself is never "busy" against itself.
        assertFalse(CallBusyPolicy.shouldBusyRejectIncoming(null, "1", "1"))
    }

    @Test
    fun outgoingRefusedWhileAnyCallLive() {
        assertTrue(CallBusyPolicy.canStartOutgoing(null, null))
        assertFalse(CallBusyPolicy.canStartOutgoing("1", null))
        assertFalse(CallBusyPolicy.canStartOutgoing(null, "1"))
    }

    // ---- Phantom-ring liveness guard ----

    @Test
    fun ringingStartsOnlyForCurrentLiveIncomingOrEarlyCall() {
        assertTrue(
            IncomingCallLivenessPolicy.canStartRinging(
                isCurrentDelegate = true,
                disconnectObserved = false,
                inviteStateName = "PJSIP_INV_STATE_INCOMING"
            )
        )
        assertTrue(
            IncomingCallLivenessPolicy.canStartRinging(
                isCurrentDelegate = true,
                disconnectObserved = false,
                inviteStateName = "PJSIP_INV_STATE_EARLY"
            )
        )
    }

    @Test
    fun callerHangupDuringSetupNeverStartsRinging() {
        // Disconnect callback already observed.
        assertFalse(
            IncomingCallLivenessPolicy.canStartRinging(
                isCurrentDelegate = true,
                disconnectObserved = true,
                inviteStateName = "PJSIP_INV_STATE_DISCONNECTED"
            )
        )
        // Native state is disconnected even if the callback is queued.
        assertFalse(
            IncomingCallLivenessPolicy.canStartRinging(
                isCurrentDelegate = true,
                disconnectObserved = false,
                inviteStateName = "PJSIP_INV_STATE_DISCONNECTED"
            )
        )
        // Delegate was removed/replaced before setup finished.
        assertFalse(
            IncomingCallLivenessPolicy.canStartRinging(
                isCurrentDelegate = false,
                disconnectObserved = false,
                inviteStateName = "PJSIP_INV_STATE_INCOMING"
            )
        )
        // Unknown/progressed states do not start an incoming alert.
        assertFalse(
            IncomingCallLivenessPolicy.canStartRinging(true, false, null)
        )
        assertFalse(
            IncomingCallLivenessPolicy.canStartRinging(
                true, false, "PJSIP_INV_STATE_CONFIRMED"
            )
        )
    }

    @Test
    fun delayedServiceStartAlertsOnlyForExactLiveSession() {
        assertTrue(IncomingCallLivenessPolicy.canAlertFromService("7", "7", true))
        assertFalse(IncomingCallLivenessPolicy.canAlertFromService("7", null, true))
        assertFalse(IncomingCallLivenessPolicy.canAlertFromService("7", "8", true))
        assertFalse(IncomingCallLivenessPolicy.canAlertFromService("7", "7", false))
        assertFalse(IncomingCallLivenessPolicy.canAlertFromService(null, "7", true))
    }

    @Test
    fun disconnectClearsAndRecordsOnlyItsOwnSession() {
        assertTrue(IncomingCallLivenessPolicy.isSessionForDisconnect("7", "7"))
        assertFalse(IncomingCallLivenessPolicy.isSessionForDisconnect("7", "8"))
        assertFalse(IncomingCallLivenessPolicy.isSessionForDisconnect("7", null))
    }

    // ---- M-21 DTMF ----

    @Test
    fun dtmfValidationAcceptsOnlyDialDigits() {
        for (d in "0123456789*#") assertTrue(DtmfPolicy.isValidDigit(d))
        for (d in "abcABC+-. /") assertFalse(DtmfPolicy.isValidDigit(d))
    }

    @Test
    fun dtmfBufferKeepsOrderAndConsumesHeadOnly() {
        val buffer = DtmfBuffer()
        assertTrue(buffer.offer(7, '1'))
        assertTrue(buffer.offer(7, '2'))
        assertFalse(buffer.offer(7, 'x'))
        assertEquals(listOf('1', '2'), buffer.snapshot(7))
        assertFalse(buffer.removeFirst(7, '2'))
        assertTrue(buffer.removeFirst(7, '1'))
        assertEquals(listOf('2'), buffer.snapshot(7))
    }

    @Test
    fun dtmfBufferNeverLeaksIntoNextCall() {
        val buffer = DtmfBuffer()
        buffer.offer(7, '9')
        // Another call sees nothing and cannot consume.
        assertEquals(emptyList<Char>(), buffer.snapshot(8))
        assertFalse(buffer.removeFirst(8, '9'))
        // Ending call 7 drops its digits.
        buffer.clear(7)
        assertTrue(buffer.isEmpty())
        // A new call taking over discards the old call's digits.
        buffer.offer(7, '5')
        buffer.offer(8, '6')
        assertEquals(listOf('6'), buffer.snapshot(8))
        assertEquals(emptyList<Char>(), buffer.snapshot(7))
    }

    // ---- M-11 DND ring ----

    @Test
    fun dndSilentRingtoneNeverRingsDefaultTone() {
        // The defect: ringtone not silenced by DND + Silent chosen
        // (null URI) rang the unpicked default tone.
        assertEquals(
            DndRingAction.VIBRATION_ONLY,
            DndRingPolicy.decide(silenceRingtone = false, silenceVibration = false, hasRingtoneUri = false)
        )
        assertEquals(
            DndRingAction.SILENT,
            DndRingPolicy.decide(silenceRingtone = false, silenceVibration = true, hasRingtoneUri = false)
        )
    }

    @Test
    fun dndRingMatrix() {
        assertEquals(
            DndRingAction.RING_WITH_VIBRATION,
            DndRingPolicy.decide(false, false, true)
        )
        assertEquals(
            DndRingAction.RING_NO_VIBRATION,
            DndRingPolicy.decide(false, true, true)
        )
        assertEquals(
            DndRingAction.VIBRATION_ONLY,
            DndRingPolicy.decide(true, false, true)
        )
        assertEquals(
            DndRingAction.SILENT,
            DndRingPolicy.decide(true, true, true)
        )
    }

    // ---- R-03 recording gate ----

    @Test
    fun recordingCaptureGatedOnMuteAndHold() {
        assertTrue(RecordingGatePolicy.feedCapture(isMuted = false, isOnHold = false))
        assertFalse(RecordingGatePolicy.feedCapture(isMuted = true, isOnHold = false))
        assertFalse(RecordingGatePolicy.feedCapture(isMuted = false, isOnHold = true))
        assertFalse(RecordingGatePolicy.feedCapture(isMuted = true, isOnHold = true))
    }

    // ---- M-20 hold reconciliation ----

    @Test
    fun holdReconciledFromMediaState() {
        assertEquals(true, HoldReconcilePolicy.reconciledHold("PJSUA_CALL_MEDIA_LOCAL_HOLD", false))
        assertEquals(false, HoldReconcilePolicy.reconciledHold("PJSUA_CALL_MEDIA_ACTIVE", true))
        // Remote hold says nothing about our local hold flag.
        assertEquals(true, HoldReconcilePolicy.reconciledHold("PJSUA_CALL_MEDIA_REMOTE_HOLD", true))
        assertEquals(false, HoldReconcilePolicy.reconciledHold("PJSUA_CALL_MEDIA_REMOTE_HOLD", false))
        assertNull(HoldReconcilePolicy.reconciledHold("PJSUA_CALL_MEDIA_NONE", true))
        assertNull(HoldReconcilePolicy.reconciledHold(null, false))
    }

    // ---- M-18 TURN validation ----

    @Test
    fun turnServerParsing() {
        val plain = TurnServerPolicy.parse("turn.example.com")
        assertEquals("turn.example.com", plain?.host)
        assertEquals(3478, plain?.port)
        assertEquals("udp", plain?.transport)

        val full = TurnServerPolicy.parse("turns:turn.example.com:5349?transport=tcp")
        assertEquals(5349, full?.port)
        assertEquals("tcp", full?.transport)

        assertEquals(5349, TurnServerPolicy.parse("turns:turn.example.com")?.port)
        assertEquals("tls", TurnServerPolicy.parse("turns:turn.example.com")?.transport)
        assertEquals("[::1]".trim('[', ']'), TurnServerPolicy.parse("[::1]:3478")?.host)
    }

    @Test
    fun turnServerRejectsGarbage() {
        assertNull(TurnServerPolicy.parse(""))
        assertNull(TurnServerPolicy.parse("  "))
        assertNull(TurnServerPolicy.parse("turn.example.com:0"))
        assertNull(TurnServerPolicy.parse("turn.example.com:70000"))
        assertNull(TurnServerPolicy.parse("turn.example.com:abc"))
        assertNull(TurnServerPolicy.parse("turn example.com"))
        assertNull(TurnServerPolicy.parse("turn.example.com?transport=sctp"))
        assertNull(TurnServerPolicy.parse("user@turn.example.com"))
    }

    // ---- M-22 outgoing account ----

    @Test
    fun outgoingAccountPrefersDefault() {
        val choices = listOf(
            OutgoingAccountChoice(1L, isDefault = false, isEnabled = true),
            OutgoingAccountChoice(2L, isDefault = true, isEnabled = true)
        )
        assertEquals(2L, OutgoingAccountPolicy.chooseId(null, choices))
        assertEquals(1L, OutgoingAccountPolicy.chooseId(1L, choices))
        // Disabled default loses to an enabled default only when both
        // exist; a lone disabled default still beats a non-default.
        val disabledDefault = listOf(
            OutgoingAccountChoice(1L, isDefault = false, isEnabled = true),
            OutgoingAccountChoice(2L, isDefault = true, isEnabled = false)
        )
        assertEquals(2L, OutgoingAccountPolicy.chooseId(null, disabledDefault))
        assertNull(OutgoingAccountPolicy.chooseId(null, emptyList()))
    }

    // ---- m-11 audio focus ----

    @Test
    fun audioFocusLossHoldsCall() {
        assertEquals(AudioFocusAction.HOLD_CALL, AudioFocusPolicy.decide(-1, true, false))
        assertEquals(AudioFocusAction.HOLD_CALL, AudioFocusPolicy.decide(-2, true, false))
        // Duck and gain never hold; gain never auto-unholds.
        assertEquals(AudioFocusAction.NONE, AudioFocusPolicy.decide(-3, true, false))
        assertEquals(AudioFocusAction.NONE, AudioFocusPolicy.decide(1, true, true))
        // No call / already held: nothing to do.
        assertEquals(AudioFocusAction.NONE, AudioFocusPolicy.decide(-1, false, false))
        assertEquals(AudioFocusAction.NONE, AudioFocusPolicy.decide(-1, true, true))
    }
}
