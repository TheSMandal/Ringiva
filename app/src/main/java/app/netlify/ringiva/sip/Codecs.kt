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
     * no metadata for it (the codec then gets no Settings toggle, and
     * SipEngine assigns it an explicit priority — telephone-event enabled
     * for DTMF, everything else without metadata disabled).
     */
    fun metadataForEngineCodec(engineCodecId: String): SipCodec? {
        val base = engineCodecBaseId(engineCodecId)
        return getDefaultCodecs().firstOrNull { it.id == base }
    }

    /**
     * Explicit engine priority for EVERY codec PJSIP reports (FIX 1.1.23).
     * Before this, codecs without registry metadata (Speex, G7221,
     * telephone-event, L16) were left at the PJSIP engine-default
     * priority — potentially above the 94–100 range assigned to known
     * codecs, so the SDP offer order was not what the code intended.
     *
     * DialDuo's scheme, adapted: G.722 > PCMA > PCMU > iLBC > GSM,
     * telephone-event enabled for DTMF. Speex/G7221/L16 explicitly
     * disabled (0). Opus and AMR are not compiled into libpjsua2.so
     * (verified from the .so: no opus/amr codec factory symbols), so
     * they never appear in codecEnum; they fall into the disabled
     * bucket so a future .so cannot silently offer them. G.729 is
     * likewise not compiled in; it keeps DialDuo's 180 slot if a
     * future .so adds it. Anything unlisted is disabled (0) — never
     * left at engine default.
     *
     * The user's codec toggles still win: a user-disabled codec gets 0.
     * The Settings codec list itself is unchanged (registry order and
     * metadata drive what is shown).
     */
    fun enginePriority(baseId: String, userDisabled: Boolean): Short {
        if (userDisabled) return 0
        return when (baseId) {
            "g722" -> 230
            "pcma" -> 210
            "pcmu" -> 200
            "g729" -> 180
            "ilbc" -> 135
            "gsm" -> 125
            "telephone-event" -> 100
            else -> 0 // speex, g7221, l16, opus, amr, anything unknown
        }
    }
}
