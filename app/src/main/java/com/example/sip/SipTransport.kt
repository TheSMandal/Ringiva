package com.example.sip

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class SipSendResult(
    val success: Boolean,
    val response: SipMessage? = null,
    val rawResponse: String = "",
    val rttMs: Long = 0,
    val error: String? = null
)

class SipTransport(
    val transportType: String = "UDP", // UDP, TCP, TLS
    val localPort: Int = 5060
) {
    private var udpSocket: DatagramSocket? = null
    private var isClosed = false

    init {
        if (transportType.equals("UDP", ignoreCase = true)) {
            try {
                udpSocket = DatagramSocket(localPort)
                udpSocket?.soTimeout = 4000
            } catch (e: Exception) {
                // Fallback to any open ephemeral port if 5060 is occupied
                try {
                    udpSocket = DatagramSocket()
                    udpSocket?.soTimeout = 4000
                } catch (_: Exception) {}
            }
        }
    }

    fun getEffectiveLocalPort(): Int {
        return udpSocket?.localPort ?: localPort
    }

    suspend fun sendAndReceive(
        message: SipMessage,
        serverHost: String,
        serverPort: Int,
        timeoutMs: Int = 4000
    ): SipSendResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val raw = message.toRawString()

        when (transportType.uppercase()) {
            "TCP" -> sendTcp(raw, serverHost, serverPort, timeoutMs, start)
            "TLS" -> sendTls(raw, serverHost, serverPort, timeoutMs, start)
            else -> sendUdp(raw, serverHost, serverPort, timeoutMs, start)
        }
    }

    private fun sendUdp(
        raw: String,
        host: String,
        port: Int,
        timeoutMs: Int,
        startTime: Long
    ): SipSendResult {
        return try {
            val socket = udpSocket ?: DatagramSocket().apply { soTimeout = timeoutMs }
            val serverAddress = InetAddress.getByName(host)
            val bytes = raw.toByteArray(Charsets.UTF_8)
            val packet = DatagramPacket(bytes, bytes.size, serverAddress, port)
            socket.send(packet)

            val recvBuf = ByteArray(4096)
            val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
            socket.receive(recvPacket)

            val rtt = System.currentTimeMillis() - startTime
            val rawRes = String(recvPacket.data, 0, recvPacket.length, Charsets.UTF_8)
            val parsed = SipMessage.parse(rawRes)

            SipSendResult(
                success = true,
                response = parsed,
                rawResponse = rawRes,
                rttMs = rtt
            )
        } catch (e: Exception) {
            SipSendResult(
                success = false,
                rttMs = System.currentTimeMillis() - startTime,
                error = e.localizedMessage ?: "UDP transmission failed"
            )
        }
    }

    private fun sendTcp(
        raw: String,
        host: String,
        port: Int,
        timeoutMs: Int,
        startTime: Long
    ): SipSendResult {
        var socket: Socket? = null
        return try {
            socket = Socket()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs

            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            writer.write(raw)
            writer.flush()

            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val sb = StringBuilder()
            var line = reader.readLine()
            while (line != null) {
                sb.append(line).append("\r\n")
                if (line.isEmpty()) {
                    break
                }
                line = reader.readLine()
            }

            val rtt = System.currentTimeMillis() - startTime
            val rawRes = sb.toString()
            val parsed = SipMessage.parse(rawRes)

            SipSendResult(
                success = true,
                response = parsed,
                rawResponse = rawRes,
                rttMs = rtt
            )
        } catch (e: Exception) {
            SipSendResult(
                success = false,
                rttMs = System.currentTimeMillis() - startTime,
                error = e.localizedMessage ?: "TCP connection failed"
            )
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    private fun sendTls(
        raw: String,
        host: String,
        port: Int,
        timeoutMs: Int,
        startTime: Long
    ): SipSendResult {
        var socket: SSLSocket? = null
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            socket = factory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.startHandshake()
            socket.soTimeout = timeoutMs

            val writer = OutputStreamWriter(socket.outputStream, Charsets.UTF_8)
            writer.write(raw)
            writer.flush()

            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            val sb = StringBuilder()
            var line = reader.readLine()
            while (line != null) {
                sb.append(line).append("\r\n")
                if (line.isEmpty()) break
                line = reader.readLine()
            }

            val rtt = System.currentTimeMillis() - startTime
            val rawRes = sb.toString()
            val parsed = SipMessage.parse(rawRes)

            SipSendResult(
                success = true,
                response = parsed,
                rawResponse = rawRes,
                rttMs = rtt
            )
        } catch (e: Exception) {
            SipSendResult(
                success = false,
                rttMs = System.currentTimeMillis() - startTime,
                error = e.localizedMessage ?: "TLS connection failed"
            )
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    fun close() {
        isClosed = true
        try {
            udpSocket?.close()
        } catch (_: Exception) {}
    }
}
