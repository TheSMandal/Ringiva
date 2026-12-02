package app.netlify.ringiva.sip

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

    /**
     * Base codec id from a PJSIP engine codec id such as "PCMU/8000/1" or
     * "opus/48000/2".
     */
    fun engineCodecBaseId(engineCodecId: String): String =
        engineCodecId.substringBefore("/").trim().lowercase()

    /**
     * Metadata for an engine-reported codec id, or null when this build has
     * no metadata for it (the codec is then left at the engine default
     * priority with no toggle, and the miss is logged by the caller).
     */
    fun metadataForEngineCodec(engineCodecId: String): SipCodec? {
        val base = engineCodecBaseId(engineCodecId)
        return getDefaultCodecs().firstOrNull { it.id == base }
    }
}
