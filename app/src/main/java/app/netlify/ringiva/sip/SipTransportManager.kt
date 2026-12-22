package app.netlify.ringiva.sip

import android.content.Context
import android.util.Base64
import android.util.Log
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.TransportConfig
import org.pjsip.pjsua2.pjsip_transport_type_e
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

class SipTransportManager {
    private val TAG = "SipTransportManager"

    var udpTransportId = -1
    var tcpTransportId = -1
    var tlsTransportId = -1

    private var hadUdp = false
    private var hadTcp = false
    private var hadTls = false

    /**
     * Creates the transport for [transportStr] if it does not exist
     * yet. Returns the transport id, or -1 when creation failed —
     * callers must fail the account honestly then (m-10) instead of
     * leaving it unpinned for PJSIP to route over another transport.
     *
     * FIX (1.1.25, R-10): TLS verifies the server against the Android
     * system CA store (exported to a PEM bundle PJSIP can read — see
     * [systemCaBundlePath]); the old config set verifyServer +
     * verifyClient with no CA anywhere, so no TLS registrar could
     * ever verify. verifyClient is off: Ringiva presents no client
     * certificate, and requiring one broke the handshake. There is
     * deliberately no insecure/self-signed opt-in.
     */
    fun createTransport(
        ep: Endpoint,
        transportStr: String,
        context: Context? = null,
        log: (String, Boolean) -> Unit
    ): Int {
        val tp = transportStr.uppercase().trim()
        try {
            when {
                tp.contains("TLS") -> {
                    if (tlsTransportId != -1) return tlsTransportId
                    val caBundle = context?.let { systemCaBundlePath(it) }
                    if (caBundle == null) {
                        log(
                            "TLS transport not created: system CA bundle unavailable; " +
                                "refusing unverified TLS",
                            true
                        )
                        return -1
                    }
                    val tlsTpCfg = TransportConfig().apply {
                        port = 0
                        tlsConfig.verifyServer = true
                        tlsConfig.verifyClient = false
                        tlsConfig.requireClientCert = false
                        tlsConfig.caListFile = caBundle
                    }
                    tlsTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TLS, tlsTpCfg)
                    hadTls = true
                    log("Created TLS transport id=$tlsTransportId (system CA verification)", false)
                    return tlsTransportId
                }
                tp.contains("TCP") -> {
                    if (tcpTransportId != -1) return tcpTransportId
                    val tcpTpCfg = TransportConfig().apply { port = 0 }
                    tcpTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TCP, tcpTpCfg)
                    hadTcp = true
                    log("Created TCP transport id=$tcpTransportId", false)
                    return tcpTransportId
                }
                else -> {
                    if (udpTransportId != -1) return udpTransportId
                    val sipTpCfg = TransportConfig().apply { port = 0 }
                    udpTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_UDP, sipTpCfg)
                    hadUdp = true
                    log("Created UDP transport id=$udpTransportId", false)
                    return udpTransportId
                }
            }
        } catch (e: Exception) {
            log("Failed to create $tp transport: ${e.message}", true)
            return -1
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

    /**
     * Closes every transport and forgets which ones existed
     * (FIX 1.1.25, m-10: the had* flags were never cleared, so a
     * later recreate resurrected transports no account uses).
     */
    fun closeTransports(ep: Endpoint, log: (String, Boolean) -> Unit) {
        closeTransportIds(ep, log)
        hadUdp = false
        hadTcp = false
        hadTls = false
    }

    private fun closeTransportIds(ep: Endpoint, log: (String, Boolean) -> Unit) {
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

    /**
     * Network-switch rebuild: close the transports bound to the old
     * interface and recreate exactly the set that existed, then clear
     * the had* flags (createTransport sets them again for the ones it
     * actually recreates). One call replaces the old close+recreate
     * pair, whose flag handling resurrected dead transports forever.
     */
    fun recreateTransports(ep: Endpoint, context: Context?, log: (String, Boolean) -> Unit) {
        val wantUdp = hadUdp
        val wantTcp = hadTcp
        val wantTls = hadTls
        closeTransportIds(ep, log)
        hadUdp = false
        hadTcp = false
        hadTls = false
        if (wantUdp) createTransport(ep, "UDP", context, log)
        if (wantTcp) createTransport(ep, "TCP", context, log)
        if (wantTls) createTransport(ep, "TLS", context, log)
        log("Transports recreated: UDP=$udpTransportId, TCP=$tcpTransportId, TLS=$tlsTransportId", false)
    }

    companion object {
        @Volatile
        private var cachedCaBundlePath: String? = null

        /**
         * Path to a PEM bundle of the Android system CA certificates,
         * written once per process into the app's private files dir.
         * PJSIP's TLS stack verifies against a CA list FILE; Android's
         * trust store is a hashed directory it cannot read, so the
         * system roots are exported via the AndroidCAStore keystore.
         * Null when the export fails — TLS then fails honestly
         * instead of silently skipping verification.
         */
        fun systemCaBundlePath(context: Context): String? {
            cachedCaBundlePath?.let { if (File(it).exists()) return it }
            return try {
                val keyStore = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
                val pem = StringBuilder()
                var count = 0
                for (alias in keyStore.aliases()) {
                    val cert = keyStore.getCertificate(alias) as? X509Certificate ?: continue
                    pem.append("-----BEGIN CERTIFICATE-----\n")
                    pem.append(
                        Base64.encodeToString(cert.encoded, Base64.NO_WRAP)
                            .chunked(64).joinToString("\n")
                    )
                    pem.append("\n-----END CERTIFICATE-----\n")
                    count++
                }
                if (count == 0) return null
                val file = File(context.filesDir, "ringiva-system-ca-bundle.pem")
                file.writeText(pem.toString())
                cachedCaBundlePath = file.absolutePath
                Log.i("SipTransportManager", "System CA bundle written: $count roots")
                file.absolutePath
            } catch (e: Throwable) {
                Log.e("SipTransportManager", "System CA bundle export failed: ${e.message}", e)
                null
            }
        }
    }
}
