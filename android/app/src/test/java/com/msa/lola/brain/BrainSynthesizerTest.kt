package com.msa.lola.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainSynthesizerTest {
    private val synthesizer = BrainSynthesizer()

    @Test fun localRouteUsesLocalAnswerOnly() {
        val result = synthesizer.synthesize(
            route = BrainRoute.LOCAL,
            local = BrainCandidate("local answer", 0.82, "local"),
            external = BrainCandidate("external answer", 0.99, "external")
        )
        assertEquals("local answer", result.text)
        assertEquals("local", result.source)
    }

    @Test fun hybridKeepsLocalOwnershipWhenAnswersAgree() {
        val result = synthesizer.synthesize(
            route = BrainRoute.HYBRID,
            local = BrainCandidate("battery voltage is 12 volts", 0.55, "local"),
            external = BrainCandidate("Battery voltage is 12 volts.", 0.91, "external")
        )
        assertTrue(result.text.contains("12 volts", ignoreCase = true))
        assertEquals("hybrid", result.source)
        assertFalse(result.requiresReview)
    }

    @Test fun hybridDisagreementIsNotSilentlyTrusted() {
        val result = synthesizer.synthesize(
            route = BrainRoute.HYBRID,
            local = BrainCandidate("value is 12", 0.40, "local"),
            external = BrainCandidate("value is 24", 0.92, "external")
        )
        assertTrue(result.requiresReview)
    }

    @Test fun externalFallbackCanReturnExternalAnswer() {
        val result = synthesizer.synthesize(
            route = BrainRoute.EXTERNAL_FALLBACK,
            local = null,
            external = BrainCandidate("fallback answer", 0.80, "external")
        )
        assertEquals("fallback answer", result.text)
        assertEquals("external", result.source)
    }
}
