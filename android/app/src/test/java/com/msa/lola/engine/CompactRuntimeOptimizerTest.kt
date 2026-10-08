package com.msa.lola.engine

import com.msa.lola.resource.ResourceDecision
import org.junit.Assert.*
import org.junit.Test

class CompactRuntimeOptimizerTest {
    private val optimizer = CompactRuntimeOptimizer()

    @Test fun disabled_local_inference_returns_minimal_fail_closed_plan() {
        val p = optimizer.plan(ResourceDecision(false, 8, 8192, 512, true, true, listOf("THERMAL")))
        assertEquals(1, p.config.threads)
        assertEquals(512, p.config.contextTokens)
        assertFalse(p.keepModelResident)
        assertFalse(p.reusePromptPrefix)
        assertEquals(128, p.prefillChunkTokens)
    }

    @Test fun balanced_mobile_plan_is_bounded_by_governor() {
        val p = optimizer.plan(ResourceDecision(true, 4, 4096, 256, false, false, emptyList()))
        assertEquals(4, p.config.threads)
        assertEquals(4096, p.config.contextTokens)
        assertEquals(256, p.config.maxNewTokens)
        assertEquals(512, p.prefillChunkTokens)
        assertTrue(p.keepModelResident)
        assertTrue(p.reusePromptPrefix)
    }

    @Test fun pressure_flags_disable_residency_and_prefix_reuse() {
        val p = optimizer.plan(ResourceDecision(true, 2, 2048, 128, true, true, listOf("MEMORY")))
        assertFalse(p.keepModelResident)
        assertFalse(p.reusePromptPrefix)
        assertEquals(256, p.prefillChunkTokens)
    }
}
