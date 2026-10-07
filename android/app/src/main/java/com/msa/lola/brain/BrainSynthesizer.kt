package com.msa.lola.brain

data class BrainCandidate(
    val text: String,
    val confidence: Double,
    val source: String
) {
    init {
        require(text.isNotBlank()) { "candidate text must not be blank" }
        require(confidence in 0.0..1.0) { "confidence must be between 0 and 1" }
        require(source.isNotBlank()) { "source must not be blank" }
    }
}

data class BrainSynthesis(
    val text: String,
    val source: String,
    val requiresReview: Boolean
)

/**
 * Trust-aware synthesis policy. Local inference remains authoritative for the
 * LOCAL route. HYBRID uses external output as corroboration/advice and marks
 * material disagreement for review rather than silently replacing local output.
 */
class BrainSynthesizer {
    fun synthesize(
        route: BrainRoute,
        local: BrainCandidate?,
        external: BrainCandidate?
    ): BrainSynthesis = when (route) {
        BrainRoute.LOCAL -> {
            val candidate = requireNotNull(local) { "LOCAL route requires a local candidate" }
            BrainSynthesis(candidate.text, candidate.source, requiresReview = false)
        }

        BrainRoute.EXTERNAL_FALLBACK -> {
            val candidate = requireNotNull(external) { "EXTERNAL_FALLBACK requires an external candidate" }
            BrainSynthesis(candidate.text, candidate.source, requiresReview = false)
        }

        BrainRoute.HYBRID -> {
            val localCandidate = requireNotNull(local) { "HYBRID route requires a local candidate" }
            val externalCandidate = requireNotNull(external) { "HYBRID route requires an external candidate" }
            val agrees = normalized(localCandidate.text) == normalized(externalCandidate.text)
            if (agrees) {
                BrainSynthesis(localCandidate.text, "hybrid", requiresReview = false)
            } else {
                BrainSynthesis(localCandidate.text, "hybrid", requiresReview = true)
            }
        }
    }

    private fun normalized(text: String): String = text
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
}
