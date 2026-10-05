package com.msa.lola.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainOrchestratorTest {
    private class FakeLocal(private val answer: String) : LocalBrainProvider {
        override fun isReady() = true
        override fun complete(prompt: String) = BrainCandidate(answer, 0.80, "local")
    }

    private class FakeExternal(private val answer: String) : ExternalProvider {
        override val name = "test-external"
        override fun isReady() = true
        override fun complete(request: ExternalBrainRequest) =
            ExternalBrainResponse(answer, name, 0.90)
    }

    @Test fun confidentRequestRemainsFullyLocal() {
        val brain = BrainOrchestrator(
            local = FakeLocal("local answer"),
            external = FakeExternal("external answer")
        )
        val result = brain.answer("hello", localConfidence = 0.85)
        assertEquals("local answer", result.text)
        assertEquals("local", result.source)
        assertFalse(result.requiresReview)
    }

    @Test fun lowConfidenceCanCrossCheckWithoutGivingAwayOwnership() {
        val brain = BrainOrchestrator(
            local = FakeLocal("value is 12"),
            external = FakeExternal("value is 24")
        )
        val result = brain.answer("check value", localConfidence = 0.30)
        assertEquals("hybrid", result.source)
        assertTrue(result.requiresReview)
    }
}
