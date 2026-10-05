package com.msa.lola.engine
enum class RoutingMode { LOCAL_ONLY, AUTO, HYBRID }
class IntelligenceRouter(private val local: LocalEngine, private val external: List<AIProvider> = emptyList()) {
    suspend fun generate(request: GenerateRequest, mode: RoutingMode): GenerateResult {
        val localHealth = local.health()
        if (localHealth.ready) {
            val first = local.generate(request)
            if (mode != RoutingMode.HYBRID || external.isEmpty()) return first
            val adviser = external.firstOrNull { it.health().ready } ?: return first
            val advisory = adviser.generate(request)
            return GenerateResult(first.text + "\n\n[External advisory: " + advisory.provider + "]\n" + advisory.text, "lola-hybrid", false)
        }
        if (mode == RoutingMode.LOCAL_ONLY) error("Local engine unavailable")
        val fallback = external.firstOrNull { it.health().ready } ?: error("No AI provider available")
        return fallback.generate(request)
    }
}
