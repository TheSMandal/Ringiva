package app.netlify.ringiva.sip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom

data class StunResult(
    val success: Boolean,
    val publicIp: String = "",
    val publicPort: Int = 0,
    val localIp: String = "",
    val localPort: Int = 0,
    val rttMs: Long = 0,
    val natType: String = "Unknown",
    val error: String? = null
)

object StunClient {
    private const val STUN_BINDING_REQUEST = 0x0001
    private const val STUN_BINDING_RESPONSE = 0x0101
    private const val MAGIC_COOKIE = 0x2112A442

    suspend fun query(stunHost: String, stunPort: Int = 19302, timeoutMs: Int = 3000): StunResult =
        withContext(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                val start = System.currentTimeMillis()
                socket = DatagramSocket()
                socket.soTimeout = timeoutMs

                val serverAddress = InetAddress.getByName(stunHost)
                val txId = ByteArray(12)
                SecureRandom().nextBytes(txId)

                // STUN Header (20 bytes):
                // Type (2 bytes) | Length (2 bytes) | Magic Cookie (4 bytes) | Transaction ID (12 bytes)
                val request = ByteArray(20)
                request[0] = (STUN_BINDING_REQUEST shr 8).toByte()
                request[1] = (STUN_BINDING_REQUEST and 0xFF).toByte()
                request[2] = 0 // Length = 0
                request[3] = 0
                request[4] = ((MAGIC_COOKIE shr 24) and 0xFF).toByte()
                request[5] = ((MAGIC_COOKIE shr 16) and 0xFF).toByte()
                request[6] = ((MAGIC_COOKIE shr 8) and 0xFF).toByte()
                request[7] = (MAGIC_COOKIE and 0xFF).toByte()
                System.arraycopy(txId, 0, request, 8, 12)

                val sendPacket = DatagramPacket(request, request.size, serverAddress, stunPort)
                socket.send(sendPacket)

                val responseBuf = ByteArray(512)
                val recvPacket = DatagramPacket(responseBuf, responseBuf.size)
                socket.receive(recvPacket)
                val rtt = System.currentTimeMillis() - start

                if (recvPacket.length >= 20) {
                    val msgType = ((responseBuf[0].toInt() and 0xFF) shl 8) or (responseBuf[1].toInt() and 0xFF)
                    if (msgType == STUN_BINDING_RESPONSE) {
                        val bodyLen = ((responseBuf[2].toInt() and 0xFF) shl 8) or (responseBuf[3].toInt() and 0xFF)
                        var offset = 20
                        val limit = minOf(20 + bodyLen, recvPacket.length)

                        var publicIp = ""
                        var publicPort = 0

                        while (offset + 4 <= limit) {
                            val attrType = ((responseBuf[offset].toInt() and 0xFF) shl 8) or (responseBuf[offset + 1].toInt() and 0xFF)
                            val attrLen = ((responseBuf[offset + 2].toInt() and 0xFF) shl 8) or (responseBuf[offset + 3].toInt() and 0xFF)
                            offset += 4

                            if (attrType == 0x0020 && attrLen >= 8) { // XOR-MAPPED-ADDRESS
                                val family = responseBuf[offset + 1].toInt() and 0xFF
                                val xPort = ((responseBuf[offset + 2].toInt() and 0xFF) shl 8) or (responseBuf[offset + 3].toInt() and 0xFF)
                                publicPort = xPort xor (MAGIC_COOKIE shr 16)

                                if (family == 0x01) { // IPv4
                                    val ipBytes = ByteArray(4)
                                    val mcBytes = byteArrayOf(
                                        ((MAGIC_COOKIE shr 24) and 0xFF).toByte(),
                                        ((MAGIC_COOKIE shr 16) and 0xFF).toByte(),
                                        ((MAGIC_COOKIE shr 8) and 0xFF).toByte(),
                                        (MAGIC_COOKIE and 0xFF).toByte()
                                    )
                                    for (b in 0..3) {
                                        ipBytes[b] = (responseBuf[offset + 4 + b].toInt() xor mcBytes[b].toInt()).toByte()
                                    }
                                    publicIp = InetAddress.getByAddress(ipBytes).hostAddress ?: ""
                                }
                            } else if (attrType == 0x0001 && attrLen >= 8) { // MAPPED-ADDRESS
                                val family = responseBuf[offset + 1].toInt() and 0xFF
                                publicPort = ((responseBuf[offset + 2].toInt() and 0xFF) shl 8) or (responseBuf[offset + 3].toInt() and 0xFF)
                                if (family == 0x01) {
                                    val ipBytes = ByteArray(4)
                                    System.arraycopy(responseBuf, offset + 4, ipBytes, 0, 4)
                                    publicIp = InetAddress.getByAddress(ipBytes).hostAddress ?: ""
                                }
                            }
                            // FIX (1.1.15): RFC 5389 pads every attribute
                            // to a 4-byte boundary — skip the padding, or
                            // the next attribute is misread and a valid
                            // response can look like a failure.
                            offset += attrLen + ((4 - (attrLen % 4)) % 4)
                        }

                        val localIp = socket.localAddress.hostAddress ?: "127.0.0.1"
                        val localPort = socket.localPort
                        val natType = if (localIp == publicIp && localPort == publicPort) {
                            "Open Internet (Direct Public IP)"
                        } else {
                            "NAT Traversal Active (Cone / Address-Restricted)"
                        }

                        return@withContext StunResult(
                            success = true,
                            publicIp = publicIp,
                            publicPort = publicPort,
                            localIp = localIp,
                            localPort = localPort,
                            rttMs = rtt,
                            natType = natType
                        )
                    }
                }
                StunResult(success = false, error = "Invalid STUN response from server")
            } catch (e: Exception) {
                StunResult(success = false, error = e.localizedMessage ?: "STUN query timed out")
            } finally {
                socket?.close()
            }
        }
}
