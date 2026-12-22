package app.netlify.ringiva

import app.netlify.ringiva.sip.CodecRegistry
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.23): codec priorities. Before this fix, codecs without
 * registry metadata (Speex, G7221, telephone-event, L16 — all compiled
 * into libpjsua2.so) were left at the PJSIP engine-default priority,
 * potentially above the 94–100 range assigned to known codecs, so the
 * SDP offer order was not what the code intended; PCMU was also
 * offered ahead of PCMA. Now EVERY reported codec gets an explicit
 * priority (DialDuo's scheme, adapted) and the user's toggles still
 * win. Pure-logic tests of the priority decision; the engine
 * application itself is verified by CI compile + on-phone proof.
 */
class CodecPriorityTest {

    @Test
    fun testEnabledOrderIsDialDuoScheme() {
        // G.722 > PCMA > PCMU > iLBC > GSM > telephone-event.
        val order = listOf("g722", "pcma", "pcmu", "ilbc", "gsm", "telephone-event")
            .map { CodecRegistry.enginePriority(it, userDisabled = false) }
        assertEquals(listOf<Short>(230, 210, 200, 135, 125, 100), order)
        assertEquals(order.sortedDescending(), order)
    }

    @Test
    fun testPcmaAheadOfPcmu() {
        // India/PSTN is A-law; DialDuo ranks PCMA above PCMU.
        assertTrue(
            CodecRegistry.enginePriority("pcma", false) >
                CodecRegistry.enginePriority("pcmu", false)
        )
    }

    @Test
    fun testTelephoneEventEnabledForDtmf() {
        assertTrue(CodecRegistry.enginePriority("telephone-event", false) > 0)
    }

    @Test
    fun testUnmanagedCodecsExplicitlyDisabled() {
        // Compiled in but must never be offered: Speex, G7221, L16.
        for (id in listOf("speex", "g7221", "l16")) {
            assertEquals("$id must be disabled", 0.toShort(),
                CodecRegistry.enginePriority(id, userDisabled = false))
        }
    }

    @Test
    fun testNotCompiledInCodecsStayDisabled() {
        // Opus/AMR are not compiled into libpjsua2.so (no codec factory
        // symbols); if a future .so adds them they must not be silently
        // offered. G.729 keeps DialDuo's 180 slot.
        assertEquals(0.toShort(), CodecRegistry.enginePriority("opus", false))
        assertEquals(0.toShort(), CodecRegistry.enginePriority("amr", false))
        assertEquals(180.toShort(), CodecRegistry.enginePriority("g729", false))
    }

    @Test
    fun testUnknownCodecDisabledNeverEngineDefault() {
        assertEquals(0.toShort(), CodecRegistry.enginePriority("something-new", false))
        assertEquals(0.toShort(), CodecRegistry.enginePriority("", false))
    }

    @Test
    fun testUserToggleWins() {
        // A user-disabled codec gets 0 whatever its scheme priority.
        for (id in listOf("g722", "pcma", "pcmu", "ilbc", "gsm")) {
            assertEquals("$id user-disabled must be 0", 0.toShort(),
                CodecRegistry.enginePriority(id, userDisabled = true))
        }
    }

    @Test
    fun testEngineIdBaseExtraction() {
        // The priority lookup keys off the base id of the engine id.
        assertEquals("pcmu", CodecRegistry.engineCodecBaseId("PCMU/8000/1"))
        assertEquals("g7221", CodecRegistry.engineCodecBaseId("G7221/32000/1"))
        assertEquals("telephone-event",
            CodecRegistry.engineCodecBaseId("telephone-event/8000/1"))
        assertEquals("speex", CodecRegistry.engineCodecBaseId("speex/16000/1"))
    }

    @Test
    fun testG7221DoesNotMatchG722Metadata() {
        // G7221 must not inherit G.722's toggle or priority.
        assertNull(CodecRegistry.metadataForEngineCodec("G7221/16000/1"))
        assertNotNull(CodecRegistry.metadataForEngineCodec("G722/16000/1"))
    }
}
