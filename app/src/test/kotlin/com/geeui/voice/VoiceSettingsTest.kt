package com.geeui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every menu setting needs a default, a label and a launch option, otherwise the screen crashes at startup. */
class VoiceSettingsTest {
    @Suppress("UNCHECKED_CAST")
    private fun table(name: String): Map<String, String> {
        val field = VoiceSettings::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(VoiceSettings) as Map<String, String>
    }

    @Test
    fun everySettingHasDefaultLabelAndExtra() {
        val fields = VoiceSettings.fields
        assertTrue("No settings found", fields.isNotEmpty())
        val keys = fields.map { it.first }
        assertEquals("Duplicate settings", keys.size, keys.toSet().size)

        val labels = table("labels")
        val extras = table("extras")
        val missing = mutableListOf<String>()
        for ((key, default) in fields) {
            if ((default as String?) == null) missing.add(key + ": defaults")
            if (labels[key].isNullOrBlank()) missing.add(key + ": labels")
            if (extras[key].isNullOrBlank()) missing.add(key + ": extras")
        }
        assertTrue("Incomplete settings: " + missing.joinToString(), missing.isEmpty())

        for (key in keys) {
            assertEquals(labels[key], VoiceSettings.label(key))
            assertEquals(extras[key], VoiceSettings.extra(key))
        }
    }

    @Test
    fun robotFaceSettingsUseOriginalDefaults() {
        val defaults = VoiceSettings.fields.toMap()
        assertEquals("off", defaults["robot_ws"])
        assertEquals("", defaults["robot_ws_token"])
        assertEquals("off", defaults["face_lipsync"])
        for (key in listOf("robot_ws", "robot_ws_token", "face_lipsync")) {
            assertEquals(key, VoiceSettings.extra(key))
        }
    }
}
