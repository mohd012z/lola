package com.msa.lola.brain

enum class BrainRoute {
    LOCAL,
    HYBRID,
    EXTERNAL_FALLBACK
}

data class BrainRequest(
    val prompt: String,
    val localReady: Boolean,
    val externalReady: Boolean,
    val confidence: Double
)

data class BrainPlan(
    val route: BrainRoute,
    val reason: String
)

/**
 * Deterministic local-first routing policy for the LOLA Android brain.
 * External providers are advisers/fallbacks, never required while the local
 * engine is available offline.
 */
class BrainPlanner(
    private val hybridConfidenceThreshold: Double = 0.55
) {
    init {
        require(hybridConfidenceThreshold in 0.0..1.0)
    }

    fun plan(request: BrainRequest): BrainPlan {
        require(request.prompt.isNotBlank()) { "prompt must not be blank" }
        require(request.confidence in 0.0..1.0) { "confidence must be between 0 and 1" }

        if (!request.localReady) {
            check(request.externalReady) { "No AI provider available" }
            return BrainPlan(
                BrainRoute.EXTERNAL_FALLBACK,
                "Local engine unavailable; using available external fallback"
            )
        }

        if (!request.externalReady) {
            return BrainPlan(
                BrainRoute.LOCAL,
                "Local engine available and external provider unavailable"
            )
        }

        return if (request.confidence < hybridConfidenceThreshold) {
            BrainPlan(
                BrainRoute.HYBRID,
                "Local confidence below hybrid threshold; external provider may advise"
            )
        } else {
            BrainPlan(
                BrainRoute.LOCAL,
                "Local confidence sufficient"
            )
        }
    }
}
