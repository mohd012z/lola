package com.lola.aigentic
import org.junit.Test
import org.junit.Assert.*
class PerformanceProfileTest {
    @Test fun defaultsRemainTurbo() {
        assertEquals(32, CompactPrompt.plan("hello", emptyList(), "system").maxTokens)
    }
    @Test fun balancedBudget() {
        assertEquals(768, CompactPrompt.plan("write code", emptyList(), "system", CompactPrompt.Profile.BALANCED).maxTokens)
    }
    @Test fun detailBudget() {
        assertEquals(1024, CompactPrompt.plan("write code", emptyList(), "system", CompactPrompt.Profile.DETAIL).maxTokens)
    }
    @Test fun profilesIncreaseBudgetWithoutChangingRequestOrExceedingCap() {
        val plans=CompactPrompt.Profile.values().map{CompactPrompt.plan("write code",emptyList(),"system",it)}
        assertEquals(listOf(384,768,1024),plans.map{it.maxTokens})
        assertEquals(1,plans.map{it.body}.distinct().size)
        assertEquals(1,plans.map{it.skillId}.distinct().size)
        assertTrue(plans.all{it.maxTokens<=1024})
    }
    @Test fun utf8RoundTrip() {
        val input = "Bahasa Melayu 中文 🚀"
        assertEquals(input, input.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8))
    }
}