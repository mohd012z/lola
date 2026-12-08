package com.msa.lola.knowledge

import org.junit.Assert.*
import org.junit.Test

class KnowledgeCascadeTest {
    private val store = object : EntityKnowledge {
        override fun find(question: String) = StarterKnowledge.facts.singleOrNull {
            KnowledgeQuery.key(it.question) == KnowledgeQuery.key(question)
        }
    }

    @Test fun bilingualFactHitIsSourceBackedAndLocal() {
        val cascade = KnowledgeCascade(store)
        val result = cascade.answer("  APA ITU GGUF?  ")!!
        assertEquals("local-knowledge", result.provider)
        assertTrue(result.local)
        assertFalse(result.needsRecheck)
        assertTrue(result.text.contains("https://"))
        assertEquals("SOURCE_BACKED", result.evidenceState)
    }

    @Test fun unknownOrCompoundQuestionsDoNotReturnUnrelatedFacts() {
        val cascade = KnowledgeCascade(store)
        assertNull(cascade.answer("what is not gguf"))
        assertNull(cascade.answer("what is gguf and how do I quantize a model"))
        assertNull(cascade.answer("latest gold price"))
    }

    @Test fun importedFactsAreNeverMarkedVerified() {
        val rows = KnowledgePack.parse("entity\tquestion\tanswer\tsource\nmanual\tWhat is X?\tY\tManual page 4")
        val result = ResponseComposer.compose(rows.single())
        assertTrue(result.needsRecheck)
        assertEquals("USER_SUPPLIED", result.evidenceState)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateNormalizedAliasesAreRejected() {
        KnowledgePack.parse("entity\tquestion\tanswer\tsource\nx\tWhat is X?\tY\tManual\nx\twhat is x\tZ\tOther")
    }

    @Test fun starterAliasesAreUnique() {
        assertEquals(StarterKnowledge.facts.size, StarterKnowledge.facts.map { KnowledgeQuery.key(it.question) }.toSet().size)
    }
}
