package com.lola.aigentic
import org.junit.Test
import org.junit.Assert.*

class CompactPromptTest {
    @Test fun standaloneSkipsHistory() {
        val p=CompactPrompt.plan("what capability u have", listOf(ChatMessage("user","OLD_CONTEXT")), "system")
        assertFalse(p.text.contains("OLD_CONTEXT"))
        assertEquals(32,p.maxTokens)
    }
    @Test fun followupKeepsRelevantHistory() {
        val p=CompactPrompt.plan("continue", listOf(ChatMessage("user","first"),ChatMessage("assistant","second")), "system")
        assertTrue(p.text.contains("second"))
        assertEquals(64,p.maxTokens)
    }
    @Test fun shortCodingRequestGetsLargerBudget() {
        assertEquals(128, CompactPrompt.plan("write Kotlin code", emptyList(),"system").maxTokens)
    }
    @Test fun previousErrorIsNotPromptContext() {
        val p=CompactPrompt.plan("continue", listOf(ChatMessage("assistant","[LOCAL error] failed")), "system")
        assertFalse(p.text.contains("failed"))
    }
    @Test(expected=IllegalArgumentException::class) fun noSilentUserTruncation() {
        CompactPrompt.plan("x".repeat(3001), emptyList(), "system")
    }
}
