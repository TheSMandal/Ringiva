package app.netlify.ringiva

import app.netlify.ringiva.data.preferences.CallControl
import app.netlify.ringiva.data.preferences.CallScreenDesigns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Call Screen Studio catalog: 20 stock designs, exactly 6 buttons
 *  each, the same 6 in Outgoing and Active (user rule, 2026-12-02). */
class CallScreenDesignsTest {

    @Test
    fun `exactly 20 designs`() {
        assertEquals(20, CallScreenDesigns.ALL.size)
    }

    @Test
    fun `design ids are unique`() {
        val ids = CallScreenDesigns.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `every design has exactly the six controls`() {
        val expected = setOf(
            CallControl.MUTE, CallControl.KEYPAD, CallControl.SPEAKER,
            CallControl.HOLD, CallControl.RECORD, CallControl.CONTACTS
        )
        CallScreenDesigns.ALL.forEach { design ->
            assertEquals(
                "design ${design.id} must have exactly 6 buttons",
                6, design.buttonOrder.size
            )
            assertEquals(
                "design ${design.id} must have the same six controls",
                expected, design.buttonOrder.toSet()
            )
        }
    }

    @Test
    fun `all hex tokens parse as colours`() {
        CallScreenDesigns.ALL.forEach { design ->
            listOf(
                design.bgTopHex, design.bgBottomHex, design.fgHex,
                design.subHex, design.accentHex, design.declineHex,
                design.brandHex
            ).forEach { hex ->
                assertTrue(
                    "design ${design.id} has a bad hex token: $hex",
                    hex.matches(Regex("#[0-9a-fA-F]{6}"))
                )
            }
        }
    }

    @Test
    fun `unknown design id falls back to vivo`() {
        assertEquals("vivo", CallScreenDesigns.byId("no-such-design").id)
    }

    @Test
    fun `old preset names map to design ids`() {
        assertEquals("vivo", CallScreenDesigns.idForOldPreset("Vivo"))
        assertEquals("oppo", CallScreenDesigns.idForOldPreset("OPPO"))
        assertEquals("motorola", CallScreenDesigns.idForOldPreset("Motorola"))
        assertEquals("samsung", CallScreenDesigns.idForOldPreset("Samsung"))
        assertEquals("google", CallScreenDesigns.idForOldPreset("Google Pixel"))
    }
}
