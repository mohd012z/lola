package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
class KnowledgeRulesTest {
    @Test fun percentagesAndUnsupportedClaims() {
        assertEquals("L3",LocalCognition.reproducible("15% daripada 200")!!.level)
        assertTrue(LocalCognition.reproducible("15% daripada 200")!!.text.startsWith("30\n"))
        assertNull(LocalCognition.reproducible("current gold price"))
        assertNull(LocalCognition.reproducible("/hypothesis A | B | C"))
    }
    @Test fun unfinishedReasoningIsNotAnAnswer() {
        assertEquals("",FrugalChat.visible("<THINK>not final"))
        assertEquals("done",FrugalChat.visible("<think>draft</think> done"))
    }
}
