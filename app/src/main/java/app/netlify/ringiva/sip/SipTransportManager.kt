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

    // v1.1.26 (NAT64/IPv6 chain): IPv6 transports are created lazily,
    // only when an account actually selects an IPv6 family — an
    // IPv4-only setup (the default) never pays for them and behaves
    // byte-identically to before.
    var udp6TransportId = -1
    var tcp6TransportId = -1
    var tls6TransportId = -1

    private var hadUdp = false
    private var hadTcp = false
    private var hadTls = false
    private var hadUdp6 = false
    private var hadTcp6 = false
    private var hadTls6 = false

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
        log: (String, Boolean) -> Unit,
        ipv6: Boolean = false
    ): Int {
        val tp = transportStr.uppercase().trim()
        try {
            when {
                tp.contains("TLS") -> {
                    if (ipv6 && tls6TransportId != -1) return tls6TransportId
                    if (!ipv6 && tlsTransportId != -1) return tlsTransportId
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
                    return if (ipv6) {
                        tls6TransportId = ep.transportCreate(
                            pjsip_transport_type_e.PJSIP_TRANSPORT_TLS6, tlsTpCfg
                        )
                        hadTls6 = true
                        log("Created TLS6 transport id=$tls6TransportId (system CA verification)", false)
                        tls6TransportId
                    } else {
                        tlsTransportId = ep.transportCreate(
                            pjsip_transport_type_e.PJSIP_TRANSPORT_TLS, tlsTpCfg
                        )
                        hadTls = true
                        log("Created TLS transport id=$tlsTransportId (system CA verification)", false)
                        tlsTransportId
                    }
                }
                tp.contains("TCP") -> {
                    if (ipv6) {
                        if (tcp6TransportId != -1) return tcp6TransportId
                        tcp6TransportId = ep.transportCreate(
                            pjsip_transport_type_e.PJSIP_TRANSPORT_TCP6,
                            TransportConfig().apply { port = 0 }
                        )
                        hadTcp6 = true
                        log("Created TCP6 transport id=$tcp6TransportId", false)
                        return tcp6TransportId
                    }
                    if (tcpTransportId != -1) return tcpTransportId
                    tcpTransportId = ep.transportCreate(
                        pjsip_transport_type_e.PJSIP_TRANSPORT_TCP,
                        TransportConfig().apply { port = 0 }
                    )
                    hadTcp = true
                    log("Created TCP transport id=$tcpTransportId", false)
                    return tcpTransportId
                }
                else -> {
                    if (ipv6) {
                        if (udp6TransportId != -1) return udp6TransportId
                        udp6TransportId = ep.transportCreate(
                            pjsip_transport_type_e.PJSIP_TRANSPORT_UDP6,
                            TransportConfig().apply { port = 0 }
                        )
                        hadUdp6 = true
                        log("Created UDP6 transport id=$udp6TransportId", false)
                        return udp6TransportId
                    }
                    if (udpTransportId != -1) return udpTransportId
                    udpTransportId = ep.transportCreate(
                        pjsip_transport_type_e.PJSIP_TRANSPORT_UDP,
                        TransportConfig().apply { port = 0 }
                    )
                    hadUdp = true
                    log("Created UDP transport id=$udpTransportId", false)
                    return udpTransportId
                }
            }
        } catch (e: Exception) {
            log("Failed to create $tp${if (ipv6) "6" else ""} transport: ${e.message}", true)
            return -1
        }
    }

    /**
     * FIX (1.1.17, DialDuo parity): the transport id for [transportStr]
     * (-1 when that transport was never created), so an account can be
     * pinned to its transport via `sipConfig.transportId` instead of
     * letting PJSIP pick one.
     */
    fun transportIdFor(transportStr: String, ipv6: Boolean = false): Int = when {
        transportStr.uppercase().contains("TLS") ->
            if (ipv6) tls6TransportId else tlsTransportId
        transportStr.uppercase().contains("TCP") ->
            if (ipv6) tcp6TransportId else tcpTransportId
        else -> if (ipv6) udp6TransportId else udpTransportId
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
        hadUdp6 = false
        hadTcp6 = false
        hadTls6 = false
    }

    private fun closeTransportIds(ep: Endpoint, log: (String, Boolean) -> Unit) {
        fun close(id: Int, name: String) {
            if (id != -1) {
                try { ep.transportClose(id) } catch (e: Throwable) {
                    log("close $name transport failed: ${e.message}", true)
                }
            }
        }
        close(udpTransportId, "UDP"); udpTransportId = -1
        close(tcpTransportId, "TCP"); tcpTransportId = -1
        close(tlsTransportId, "TLS"); tlsTransportId = -1
        close(udp6TransportId, "UDP6"); udp6TransportId = -1
        close(tcp6TransportId, "TCP6"); tcp6TransportId = -1
        close(tls6TransportId, "TLS6"); tls6TransportId = -1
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
        val wantUdp6 = hadUdp6
        val wantTcp6 = hadTcp6
        val wantTls6 = hadTls6
        closeTransportIds(ep, log)
        hadUdp = false
        hadTcp = false
        hadTls = false
        hadUdp6 = false
        hadTcp6 = false
        hadTls6 = false
        if (wantUdp) createTransport(ep, "UDP", context, log)
        if (wantTcp) createTransport(ep, "TCP", context, log)
        if (wantTls) createTransport(ep, "TLS", context, log)
        if (wantUdp6) createTransport(ep, "UDP", context, log, ipv6 = true)
        if (wantTcp6) createTransport(ep, "TCP", context, log, ipv6 = true)
        if (wantTls6) createTransport(ep, "TLS", context, log, ipv6 = true)
        log(
            "Transports recreated: UDP=$udpTransportId, TCP=$tcpTransportId, " +
                "TLS=$tlsTransportId, UDP6=$udp6TransportId, TCP6=$tcp6TransportId, " +
                "TLS6=$tls6TransportId",
            false
        )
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
