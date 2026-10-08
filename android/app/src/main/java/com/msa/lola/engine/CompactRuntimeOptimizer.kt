package com.msa.lola.engine

import com.msa.lola.resource.ResourceDecision

/**
 * Converts the existing Android resource-governor decision into a compact
 * inference configuration. This is intentionally backend-neutral: it keeps
 * optimization policy in LOLA instead of coupling routing to one ML runtime.
 */
data class CompactRuntimePlan(
    val config: GgufRuntimeConfig,
    val keepModelResident: Boolean,
    val reusePromptPrefix: Boolean,
    val prefillChunkTokens: Int,
)

class CompactRuntimeOptimizer {
    fun plan(decision: ResourceDecision): CompactRuntimePlan {
        if (!decision.allowLocalInference) {
            return CompactRuntimePlan(
                config = GgufRuntimeConfig(threads = 1, contextTokens = 512, maxNewTokens = 64),
                keepModelResident = false,
                reusePromptPrefix = false,
                prefillChunkTokens = 128,
            )
        }

        val context = decision.maxContextTokens.coerceIn(512, 32768)
        val output = decision.maxNewTokens.coerceIn(1, minOf(2048, context - 1))
        val threads = decision.maxThreads.coerceIn(1, 16)

        // Large batches improve prefill throughput but cost memory. Bound the
        // chunk by the resource governor's context rather than hard-coding a
        // desktop-sized batch on every phone.
        val prefill = when {
            context >= 8192 && threads >= 6 -> 1024
            context >= 4096 && threads >= 4 -> 512
            context >= 2048 -> 256
            else -> 128
        }

        return CompactRuntimePlan(
            config = GgufRuntimeConfig(
                threads = threads,
                contextTokens = context,
                maxNewTokens = output,
            ),
            keepModelResident = !decision.unloadInactiveModels,
            reusePromptPrefix = !decision.unloadInactiveModels,
            prefillChunkTokens = prefill.coerceAtMost(context),
        )
    }
}
