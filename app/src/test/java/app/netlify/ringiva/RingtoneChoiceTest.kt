package app.netlify.ringiva

import app.netlify.ringiva.audio.BUILTIN_RINGTONES
import app.netlify.ringiva.audio.ringtoneSourceLabel
import app.netlify.ringiva.data.preferences.RingtoneConfig
import org.junit.Assert.*
import org.junit.Test

/** Incoming-call ringtone (v1.1.9): three real sources — built-in tones
 *  bundled in the app, the phone's own ringtone list (system picker),
 *  and a custom audio file — plus Default and Silent. */
class RingtoneChoiceTest {

    @Test
    fun testBuiltinRingtones_areRealEntries() {
        // Four bundled tones, each with a unique id, a name and a real
        // raw resource — no fake entries.
        assertEquals(4, BUILTIN_RINGTONES.size)
        assertEquals(4, BUILTIN_RINGTONES.map { it.id }.toSet().size)
        BUILTIN_RINGTONES.forEach { tone ->
            assertTrue(tone.id.isNotBlank())
            assertTrue(tone.name.isNotBlank())
            assertTrue(tone.resId != 0)
        }
    }

    @Test
    fun testDefaultConfig_isPhoneDefault() {
        val config = RingtoneConfig()
        assertEquals("default", config.source)
        assertEquals("chime", config.builtinId)
        assertNull(config.phoneUri)
        assertNull(config.customName)
        assertNull(config.customPath)
    }

    @Test
    fun testSourceLabels() {
        assertEquals("Built-in", ringtoneSourceLabel("builtin"))
        assertEquals("Phone default", ringtoneSourceLabel("phone"))
        assertEquals("Custom", ringtoneSourceLabel("custom"))
        assertEquals("Silent", ringtoneSourceLabel("silent"))
        assertEquals("Default", ringtoneSourceLabel("default"))
        assertEquals("Default", ringtoneSourceLabel("unknown"))
    }
}
