package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PreferencesTest {
    @Test
    fun defaultsAreDocumentedFloor() {
        val p = Preferences()
        assertEquals(16, p.fontSize)
        assertFalse(p.ttsEnabled)
        assertEquals(1.0f, p.ttsRate)
        assertEquals("concise", p.chatStyle)
    }

    @Test
    fun fontRangeEnforced() {
        for (bad in listOf(9, 41, 0, -5)) {
            try { Preferences(fontSize = bad); fail("no error for $bad") }
            catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("font_size")) }
        }
        for (ok in listOf(10, 16, 40)) assertTrue(Preferences(fontSize = ok).fontSize == ok)
    }

    @Test
    fun ttsRateEnforced() {
        try { Preferences(ttsRate = 99f); fail("no error") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("tts_rate")) }
    }

    @Test
    fun chatStyleEnforced() {
        try { Preferences(chatStyle = "nonsense"); fail("no error") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("chat_style")) }
        for (s in Preferences.CHAT_STYLES) assertEquals(s, Preferences(chatStyle = s).chatStyle)
    }

    @Test
    fun textFieldCapEnforced() {
        try { Preferences(template = "x".repeat(Preferences.MAX_TEXT_FIELD + 1)); fail("no error") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("template")) }
    }

    @Test
    fun jsonRoundtrip() {
        val p = Preferences(fontSize = 22, ttsEnabled = true, ttsRate = 1.2f, chatStyle = "detailed",
            template = "You are \"Lola\".", instruction = "line1\nline2")
        val back = Preferences.fromJson(p.toJson())
        assertEquals(22, back.fontSize)
        assertTrue(back.ttsEnabled)
        assertEquals(1.2f, back.ttsRate)
        assertEquals("detailed", back.chatStyle)
        assertEquals(p.template, back.template)
        assertEquals(p.instruction, back.instruction)
    }

    @Test
    fun fromJsonRejectsOutOfRange() {
        try { Preferences.fromJson("""{"font_size":999}"""); fail("no error") }
        catch (e: Exception) { assertTrue(e.message!!.contains("font_size")) }
    }
}
