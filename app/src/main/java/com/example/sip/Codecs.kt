package com.example.sip

data class SipCodec(
    val id: String,
    val name: String,
    val rtpPayloadType: Int,
    val clockRate: Int,
    val channels: Int,
    val bitrateKbps: String,
    val description: String,
    var isEnabled: Boolean = true,
    var priority: Int = 1
)

object CodecRegistry {
    fun getDefaultCodecs(): List<SipCodec> {
        return listOf(
            SipCodec(
                id = "opus",
                name = "Opus",
                rtpPayloadType = 111,
                clockRate = 48000,
                channels = 2,
                bitrateKbps = "6-510 kbps (Adaptive)",
                description = "High-definition wideband audio with low latency and adaptive bitrate.",
                isEnabled = true,
                priority = 1
            ),
            SipCodec(
                id = "pcmu",
                name = "G.711 μ-law (PCMU)",
                rtpPayloadType = 0,
                clockRate = 8000,
                channels = 1,
                bitrateKbps = "64 kbps",
                description = "Universal North American & Japan PSTN standard audio codec.",
                isEnabled = true,
                priority = 2
            ),
            SipCodec(
                id = "pcma",
                name = "G.711 A-law (PCMA)",
                rtpPayloadType = 8,
                clockRate = 8000,
                channels = 1,
                bitrateKbps = "64 kbps",
                description = "Universal European & International PSTN standard audio codec.",
                isEnabled = true,
                priority = 3
            ),
            SipCodec(
                id = "g722",
                name = "G.722",
                rtpPayloadType = 9,
                clockRate = 16000,
                channels = 1,
                bitrateKbps = "64 kbps",
                description = "Wideband audio coding providing crisp speech intelligibility.",
                isEnabled = true,
                priority = 4
            ),
            SipCodec(
                id = "gsm",
                name = "GSM 06.10",
                rtpPayloadType = 3,
                clockRate = 8000,
                channels = 1,
                bitrateKbps = "13 kbps",
                description = "Low-bandwidth cellular standard speech codec.",
                isEnabled = true,
                priority = 5
            ),
            SipCodec(
                id = "amr",
                name = "AMR-NB",
                rtpPayloadType = 96,
                clockRate = 8000,
                channels = 1,
                bitrateKbps = "12.2 kbps",
                description = "3GPP mobile standard multi-rate speech compression.",
                isEnabled = true,
                priority = 6
            ),
            SipCodec(
                id = "ilbc",
                name = "iLBC",
                rtpPayloadType = 97,
                clockRate = 8000,
                channels = 1,
                bitrateKbps = "15.2 kbps",
                description = "Internet Low Bitrate Codec with robust packet loss concealment.",
                isEnabled = true,
                priority = 7
            )
        )
    }

    fun buildSdpMediaLines(codecs: List<SipCodec>, localIp: String, rtpPort: Int): String {
        val enabled = codecs.filter { it.isEnabled }.sortedBy { it.priority }
        val payloadNumbers = enabled.joinToString(" ") { it.rtpPayloadType.toString() }

        val sb = StringBuilder()
        sb.append("v=0\r\n")
        sb.append("o=voiphone ${System.currentTimeMillis()} 1 IN IP4 $localIp\r\n")
        sb.append("s=Voiphone Call Session\r\n")
        sb.append("c=IN IP4 $localIp\r\n")
        sb.append("t=0 0\r\n")
        sb.append("m=audio $rtpPort RTP/AVP $payloadNumbers\r\n")
        for (c in enabled) {
            sb.append("a=rtpmap:${c.rtpPayloadType} ${c.name.split(" ")[0]}/${c.clockRate}/${c.channels}\r\n")
        }
        sb.append("a=sendrecv\r\n")
        sb.append("a=rtcp-mux\r\n")
        return sb.toString()
    }
}
