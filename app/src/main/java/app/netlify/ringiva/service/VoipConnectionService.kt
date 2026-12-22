package app.netlify.ringiva.service

import android.net.Uri
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.CallAudioState
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import app.netlify.ringiva.sip.CallState
import app.netlify.ringiva.sip.SipEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class VoipConnectionService : ConnectionService() {

    companion object {
        private val connections = ConcurrentHashMap<Int, VoipConnection>()

        fun getConnection(callId: Int): VoipConnection? = connections[callId]

        /**
         * Incoming-call sync: when the user answers from the in-app
         * IncomingCallScreen, the SIP engine answers directly and
         * never goes through this Connection — so the Telecom
         * connection must be driven here, or the system keeps
         * showing a ringing call after the user has already answered
         * in the app. Touches only the Connection object; never
         * calls back into the engine, so there is no answer loop.
         */
        fun markConnectionActive(callId: Int) {
            connections[callId]?.let { conn ->
                try { conn.setActive() } catch (_: Throwable) {}
            }
        }

        /**
         * Same sync for a call that ended without the Telecom
         * Connection being told: remote hangup while still ringing,
         * or decline from the in-app screen. Removes the connection
         * from the map first, so a second disconnect (e.g. from
         * VoipConnection.onDisconnect or the outgoing-call tracker)
         * is a no-op. No-op when no Telecom connection exists for
         * this call.
         */
        fun disconnectConnection(
            callId: Int,
            cause: Int = DisconnectCause.REJECTED
        ) {
            val conn = connections.remove(callId) ?: return
            try {
                conn.setDisconnected(DisconnectCause(cause))
                conn.destroy()
            } catch (_: Throwable) {}
        }

        fun disconnectCall(callId: Int) {
            connections[callId]?.let { conn ->
                try {
                    conn.setDisconnected(android.telecom.DisconnectCause(android.telecom.DisconnectCause.LOCAL))
                    conn.destroy()
                } catch (_: Throwable) {}
                connections.remove(callId)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val number = request?.address?.schemeSpecificPart ?: ""
        val requestedCallId = request?.extras?.getInt("app.netlify.ringiva.EXTRA_CALL_ID", -1) ?: -1
        val engine = SipEngine.getInstance(applicationContext)

        // M7: place the REAL SIP call first. A Connection must never
        // report Active without a SIP call behind it.
        val callStartedAt = System.currentTimeMillis()
        val started = try {
            engine.startOutgoingCall(number)
        } catch (_: Throwable) {
            false
        }
        if (!started) {
            // No account, no registration, or the INVITE failed:
            // report the failure to the system dialer instead of a
            // fake connected call. The reason is in
            // SipEngine.lastCallError (surfaced as a toast by the
            // in-app call flow).
            val failed = VoipConnection(number, false, requestedCallId)
            failed.setDisconnected(DisconnectCause(DisconnectCause.ERROR))
            failed.destroy()
            return failed
        }

        // Real INVITE sent: dialing until the engine reports CONNECTED.
        val realCallId = resolveOutgoingCallId(engine, requestedCallId, callStartedAt)
        val callId = if (realCallId >= 0) realCallId else requestedCallId
        val connection = VoipConnection(number, false, callId)
        connection.setDialing()
        if (callId >= 0) {
            connections[callId] = connection
        }
        trackOutgoingCallState(engine, connection, callId)
        return connection
    }

    /**
     * M7: startOutgoingCall posts its session to the main thread, so it
     * may not be visible yet. Poll briefly (<= 1 s) for the DIALING
     * session this call just created; fall back to the id Telecom
     * supplied. The start-time guard keeps a stale session from an
     * earlier call from being mistaken for this one.
     */
    private fun resolveOutgoingCallId(
        engine: SipEngine,
        requestedCallId: Int,
        callStartedAt: Long
    ): Int {
        val deadline = System.currentTimeMillis() + 1000L
        while (System.currentTimeMillis() < deadline) {
            val session = engine.activeCall.value
            if (session != null && !session.isIncoming &&
                session.state == CallState.DIALING &&
                session.startTimeMs >= callStartedAt - 1000L
            ) {
                session.callId.toIntOrNull()?.let { return it }
            }
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                break
            }
        }
        return requestedCallId
    }

    /**
     * M7: drive the Telecom connection state from the real SIP call
     * states — CONNECTED (or ON_HOLD) -> Active, DISCONNECTED or the
     * session disappearing -> Disconnected. A local hangup goes through
     * VoipConnection.onDisconnect() instead, so a disconnect observed
     * here is an engine/remote-side end. The collector stops itself
     * once the call is over.
     */
    private fun trackOutgoingCallState(
        engine: SipEngine,
        connection: VoipConnection,
        callId: Int
    ) {
        serviceScope.launch {
            var sawSession = false
            var trackedId: Int? = if (callId >= 0) callId else null
            engine.activeCall.collect { session ->
                val ours = when {
                    session == null -> false
                    trackedId != null -> session.callId.toIntOrNull() == trackedId
                    !session.isIncoming && session.state == CallState.DIALING -> {
                        trackedId = session.callId.toIntOrNull()
                        true
                    }
                    else -> false
                }
                if (!ours) {
                    if (session == null && sawSession) {
                        connection.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                        connection.destroy()
                        connections.remove(callId)
                        throw CancellationException("Outgoing call session ended")
                    }
                    return@collect
                }
                sawSession = true
                // session is non-null here in practice (null -> !ours ->
                // return@collect above), but the compiler cannot prove it
                // through the `ours` when-expression; ?. keeps a null
                // session in the else branch (stay dialing).
                when (session?.state) {
                    CallState.CONNECTED, CallState.ON_HOLD -> connection.setActive()
                    CallState.DISCONNECTED -> {
                        connection.setDisconnected(DisconnectCause(DisconnectCause.REMOTE))
                        connection.destroy()
                        connections.remove(callId)
                        throw CancellationException("Outgoing call disconnected")
                    }
                    else -> { /* DIALING / RINGING: stay dialing */ }
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val number = request?.address?.schemeSpecificPart ?: ""
        val callId = request?.extras?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)?.getInt("app.netlify.ringiva.EXTRA_CALL_ID", -1) ?: -1
        val connection = VoipConnection(number, true, callId)
        connection.setRinging()
        if (callId >= 0) {
            connections[callId] = connection
        }
        return connection
    }

    inner class VoipConnection(
        private val number: String,
        private val isIncoming: Boolean,
        private val callId: Int
    ) : Connection() {
        init {
            setAddress(Uri.fromParts("tel", number, null), TelecomManager.PRESENTATION_ALLOWED)
            connectionCapabilities = CAPABILITY_MUTE or CAPABILITY_SUPPORT_HOLD or CAPABILITY_HOLD
            @Suppress("DEPRECATION")
            setAudioModeIsVoip(true)
        }

        override fun onAnswer() {
            super.onAnswer()
            setActive()
            SipEngine.getInstance(applicationContext).answerIncomingCall()
        }

        override fun onReject() {
            super.onReject()
            setDisconnected(android.telecom.DisconnectCause(android.telecom.DisconnectCause.REJECTED))
            destroy()
            connections.remove(callId)
            SipEngine.getInstance(applicationContext).rejectIncomingCall()
        }

        override fun onDisconnect() {
            super.onDisconnect()
            setDisconnected(android.telecom.DisconnectCause(android.telecom.DisconnectCause.LOCAL))
            destroy()
            connections.remove(callId)
            SipEngine.getInstance(applicationContext).endCall()
        }

        // FIX (1.1.25, M-20): absolute hold/unhold. Both callbacks
        // used to toggleHold(), so any desync between Telecom and
        // the in-app button inverted the hold state.
        override fun onHold() {
            super.onHold()
            setOnHold()
            SipEngine.getInstance(applicationContext).setHoldAbsolute(true)
        }

        override fun onUnhold() {
            super.onUnhold()
            setActive()
            SipEngine.getInstance(applicationContext).setHoldAbsolute(false)
        }

        /**
         * FIX (1.1.25, R-02): CAPABILITY_MUTE was advertised with no
         * handler, so muting from the system call UI, a Bluetooth
         * headset or a car showed muted while the SIP mic kept
         * sending. Absolute set (never toggle) into the engine.
         */
        override fun onMuteStateChanged(isMuted: Boolean) {
            super.onMuteStateChanged(isMuted)
            SipEngine.getInstance(applicationContext).setMuteAbsolute(isMuted)
        }

        /**
         * FIX (1.1.25, R-02/M-19): the system/BT route is synced into
         * the engine router. Only an actual change is applied, so
         * this cannot fight the in-app Speaker button in a loop:
         * routing updates session flags, and a callback that already
         * matches them is a no-op.
         */
        override fun onCallAudioStateChanged(state: CallAudioState?) {
            super.onCallAudioStateChanged(state)
            val route = state?.route ?: return
            val engine = SipEngine.getInstance(applicationContext)
            val session = engine.activeCall.value ?: return
            val router = engine.audioRouter ?: return
            when (route) {
                CallAudioState.ROUTE_SPEAKER ->
                    if (!session.isSpeakerOn) router.routeAudioToSpeaker(true)
                CallAudioState.ROUTE_BLUETOOTH ->
                    if (!session.isBluetoothOn) {
                        if (!router.routeAudioToBluetooth()) router.routeAudioToEarpiece()
                    }
                CallAudioState.ROUTE_EARPIECE ->
                    if (session.isSpeakerOn || session.isBluetoothOn) {
                        router.routeAudioToEarpiece()
                    }
                // ROUTE_WIRED_HEADSET: the OS owns the wired path.
                else -> Unit
            }
            // Telecom also reports mute here on some devices.
            if (state.isMuted != session.isMuted) {
                engine.setMuteAbsolute(state.isMuted)
            }
        }
    }
}
