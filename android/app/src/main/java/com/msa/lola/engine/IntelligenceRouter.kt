package com.msa.lola.engine

enum class RoutingMode { LOCAL_ONLY, AUTO, HYBRID }

class IntelligenceRouter(
    private val local: LocalEngine,
    private val external: List<AIProvider> = emptyList(),
    private val hybridSynthesizer: HybridSynthesizer = HybridSynthesizer(),
) {
    suspend fun generate(request: GenerateRequest, mode: RoutingMode): GenerateResult {
        val localHealth = local.health()
        if (localHealth.ready) {
            val first = local.generate(request)
            if (mode != RoutingMode.HYBRID || external.isEmpty()) return first
            val adviser = external.firstOrNull { it.health().ready } ?: return first.copy(
                evidenceState = "SINGLE_SOURCE",
                provenance = listOf(first.provider),
                needsRecheck = true,
            )
            val advisory = try {
                adviser.generate(request)
            } catch (_: Throwable) {
                return first.copy(
                    evidenceState = "SINGLE_SOURCE",
                    provenance = listOf(first.provider),
                    needsRecheck = true,
                )
            }
            val synthesis = hybridSynthesizer.synthesize(first, advisory)
            return GenerateResult(
                text = synthesis.text,
                provider = "lola-hybrid",
                local = false,
                evidenceState = synthesis.state.name,
                provenance = synthesis.providers,
                needsRecheck = synthesis.needsRecheck,
            )
        }
        if (mode == RoutingMode.LOCAL_ONLY) error("Local engine unavailable")
        val fallback = external.firstOrNull { it.health().ready } ?: error("No AI provider available")
        return fallback.generate(request)
    }
}
