package app.netlify.ringiva.sip

import android.util.Log
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.TransportConfig
import org.pjsip.pjsua2.pjsip_transport_type_e

class SipTransportManager {
    private val TAG = "SipTransportManager"

    var udpTransportId = -1
    var tcpTransportId = -1
    var tlsTransportId = -1

    private var hadUdp = false
    private var hadTcp = false
    private var hadTls = false

    fun createTransport(ep: Endpoint, transportStr: String, log: (String, Boolean) -> Unit) {
        val tp = transportStr.uppercase().trim()
        try {
            when {
                tp.contains("TLS") -> {
                    if (tlsTransportId != -1) return
                    // Certificate verification is unconditional: there is no
                    // per-account "allow insecure TLS" opt-in in the account
                    // model, so insecure TLS must never be the silent default.
                    val tlsTpCfg = TransportConfig().apply {
                        port = 0
                        tlsConfig.verifyServer = true
                        tlsConfig.verifyClient = true
                    }
                    tlsTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TLS, tlsTpCfg)
                    hadTls = true
                    log("Created TLS transport id=$tlsTransportId", false)
                }
                tp.contains("TCP") -> {
                    if (tcpTransportId != -1) return
                    val tcpTpCfg = TransportConfig().apply { port = 0 }
                    tcpTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TCP, tcpTpCfg)
                    hadTcp = true
                    log("Created TCP transport id=$tcpTransportId", false)
                }
                else -> {
                    if (udpTransportId != -1) return
                    val sipTpCfg = TransportConfig().apply { port = 0 }
                    udpTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_UDP, sipTpCfg)
                    hadUdp = true
                    log("Created UDP transport id=$udpTransportId", false)
                }
            }
        } catch (e: Exception) {
            log("Failed to create $tp transport: ${e.message}", true)
        }
    }

    /**
     * FIX (1.1.17, DialDuo parity): the transport id for [transportStr]
     * (-1 when that transport was never created), so an account can be
     * pinned to its transport via `sipConfig.transportId` instead of
     * letting PJSIP pick one.
     */
    fun transportIdFor(transportStr: String): Int = when {
        transportStr.uppercase().contains("TLS") -> tlsTransportId
        transportStr.uppercase().contains("TCP") -> tcpTransportId
        else -> udpTransportId
    }

    fun closeTransports(ep: Endpoint, log: (String, Boolean) -> Unit) {
        if (udpTransportId != -1) {
            try { ep.transportClose(udpTransportId) } catch (e: Throwable) { log("close UDP transport failed: ${e.message}", true) }
            udpTransportId = -1
        }
        if (tcpTransportId != -1) {
            try { ep.transportClose(tcpTransportId) } catch (e: Throwable) { log("close TCP transport failed: ${e.message}", true) }
            tcpTransportId = -1
        }
        if (tlsTransportId != -1) {
            try { ep.transportClose(tlsTransportId) } catch (e: Throwable) { log("close TLS transport failed: ${e.message}", true) }
            tlsTransportId = -1
        }
    }

    fun recreateTransports(ep: Endpoint, log: (String, Boolean) -> Unit) {
        if (hadUdp) createTransport(ep, "UDP", log)
        if (hadTcp) createTransport(ep, "TCP", log)
        if (hadTls) createTransport(ep, "TLS", log)
        log("Transports recreated: UDP=$udpTransportId, TCP=$tcpTransportId, TLS=$tlsTransportId", false)
    }
}
