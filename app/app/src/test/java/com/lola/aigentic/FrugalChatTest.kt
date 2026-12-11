package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
class FrugalChatTest {
    private val small=FrugalChat.Candidate("tiny",100L,10L)
    private val big=FrugalChat.Candidate("large",300L,30L)
    @Test fun goodAnswerDoesNotEscalate() {
        val seen=mutableListOf<String>()
        val out=FrugalChat.execute(small,listOf(small,big),100L,{false}){seen.add(it.id);"A useful answer."}
        assertEquals(listOf("tiny"),seen)
        assertEquals(1,out.attempts)
    }
    @Test fun badOutputRetriesOnceWithinMemoryBudget() {
        val out=FrugalChat.execute(small,listOf(small,big),100L,{false}){if(it.id=="tiny")"<think>unfinished" else "A useful answer."}
        assertEquals("large",out.modelId)
        assertEquals(2,out.attempts)
        val blocked=FrugalChat.execute(small,listOf(small,big),29L,{false}){""}
        assertEquals(1,blocked.attempts)
        assertEquals("unresolved",blocked.quality)
    }
    @Test fun exceptionsAndCancellationDoNotRetry() {
        var count=0
        try { FrugalChat.execute(small,listOf(big),100L,{false}){count++;error("native timeout")} ; fail("expected exception") } catch(e:IllegalStateException){assertEquals("native timeout",e.message)}
        assertEquals(1,count)
        try { FrugalChat.execute(small,listOf(big),100L,{true}){count++;"answer"} ; fail("expected cancellation") } catch(e:IllegalStateException){assertEquals("Request cancelled",e.message)}
        assertEquals(1,count)
    }
    @Test fun generalQuestionsAreNotForcedIntoWorkspaceTools() {
        assertFalse(FastContext.requiresTools("Explain how a function works"))
        assertTrue(FastContext.requiresTools("repair Main.kt"))
        assertTrue(FastContext.requiresTools("list my models"))
        assertTrue(FastContext.requiresWorkspace("code analisys"))
        assertTrue(CompactPrompt.plan("Terangkan fungsi ini",emptyList(),"system").maxTokens>=128)
    }
}
