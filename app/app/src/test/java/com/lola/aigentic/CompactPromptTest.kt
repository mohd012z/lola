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
        assertEquals(384, CompactPrompt.plan("write Kotlin code", emptyList(),"system").maxTokens)
    }
    @Test fun structuredPlannerDoesNotMixHistoricalTextOrProseSkill(){
        val p=CompactPrompt.plan("You are the planning head of LOLA Aigentic. Reply with ONLY a JSON array of step objects.",listOf(ChatMessage("assistant","OLD_UNRELATED"),ChatMessage("memory","OLD_MEMORY")),"system")
        assertEquals("structured",p.skillId)
        assertEquals(0.1f,p.temperature,0.001f)
        assertFalse(p.body.contains("OLD_UNRELATED"))
        assertFalse(p.body.contains("OLD_MEMORY"))
        assertTrue(p.system.contains("JSON"))
    }
    @Test fun taskSkillsAndBudgetAreSpecific(){
        assertEquals("database",CompactPrompt.plan("repair SQLite migration",emptyList(),"system").skillId)
        assertEquals("research",CompactPrompt.plan("research evidence",emptyList(),"system").skillId)
        val p=CompactPrompt.plan("write Kotlin code",emptyList(),"system")
        assertEquals(0.2f,p.temperature,0.001f)
        assertTrue(p.body.endsWith("User: write Kotlin code"))
        assertTrue(p.system.contains("tests"))
    }
    @Test fun previousErrorIsNotPromptContext() {
        val p=CompactPrompt.plan("continue", listOf(ChatMessage("assistant","[LOCAL error] failed")), "system")
        assertFalse(p.text.contains("failed"))
    }
    @Test(expected=IllegalArgumentException::class) fun noSilentUserTruncation() {
        CompactPrompt.plan("x".repeat(3001), emptyList(), "system")
    }
}
