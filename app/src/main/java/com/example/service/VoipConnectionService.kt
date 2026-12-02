package com.example.service

import android.net.Uri
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.example.sip.SipEngine
import java.util.concurrent.ConcurrentHashMap

class VoipConnectionService : ConnectionService() {

    companion object {
        private val connections = ConcurrentHashMap<Int, VoipConnection>()

        fun getConnection(callId: Int): VoipConnection? = connections[callId]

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

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val number = request?.address?.schemeSpecificPart ?: ""
        val callId = request?.extras?.getInt("com.example.EXTRA_CALL_ID", -1) ?: -1
        val connection = VoipConnection(number, false, callId)
        connection.setInitializing()
        connection.setActive()
        if (callId >= 0) {
            connections[callId] = connection
        }
        return connection
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val number = request?.address?.schemeSpecificPart ?: ""
        val callId = request?.extras?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)?.getInt("com.example.EXTRA_CALL_ID", -1) ?: -1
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

        override fun onHold() {
            super.onHold()
            setOnHold()
            SipEngine.getInstance(applicationContext).toggleHold()
        }

        override fun onUnhold() {
            super.onUnhold()
            setActive()
            SipEngine.getInstance(applicationContext).toggleHold()
        }
    }
}
