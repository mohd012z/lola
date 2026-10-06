package com.msa.lola.brain

import org.junit.Assert.assertEquals
import org.junit.Test

class BrainPlannerTest {
    private val planner = BrainPlanner()

    @Test fun routinePromptStaysLocal() {
        val plan = planner.plan(BrainRequest(prompt = "Summarize these notes", localReady = true, externalReady = true, confidence = 0.86))
        assertEquals(BrainRoute.LOCAL, plan.route)
    }

    @Test fun lowConfidenceUsesHybridWhenExternalIsAvailable() {
        val plan = planner.plan(BrainRequest(prompt = "Cross-check this difficult conclusion", localReady = true, externalReady = true, confidence = 0.35))
        assertEquals(BrainRoute.HYBRID, plan.route)
    }

    @Test fun offlineNeverRequiresExternalProvider() {
        val plan = planner.plan(BrainRequest(prompt = "Help offline", localReady = true, externalReady = false, confidence = 0.20))
        assertEquals(BrainRoute.LOCAL, plan.route)
    }

    @Test fun externalFallbackRequiresLocalUnavailable() {
        val plan = planner.plan(BrainRequest(prompt = "Answer", localReady = false, externalReady = true, confidence = 0.0))
        assertEquals(BrainRoute.EXTERNAL_FALLBACK, plan.route)
    }
}
