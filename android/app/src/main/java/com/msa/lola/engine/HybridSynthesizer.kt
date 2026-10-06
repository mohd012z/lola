package com.msa.lola.engine

enum class HybridEvidenceState { AGREEMENT, CONTRADICTION, SINGLE_SOURCE }

data class HybridSynthesis(
    val text: String,
    val state: HybridEvidenceState,
    val providers: List<String>,
    val needsRecheck: Boolean,
)

class HybridSynthesizer {
    fun synthesize(local: GenerateResult, external: GenerateResult): HybridSynthesis {
        require(local.local) { "Hybrid local candidate must be local" }
        require(!external.local) { "Hybrid external candidate must be external" }
        val localText = local.text.trim()
        val externalText = external.text.trim()
        require(localText.isNotEmpty() && externalText.isNotEmpty()) { "Hybrid candidates must not be empty" }

        val agrees = normalized(localText) == normalized(externalText)
        return if (agrees) {
            HybridSynthesis(
                text = localText,
                state = HybridEvidenceState.AGREEMENT,
                providers = listOf(local.provider, external.provider),
                needsRecheck = false,
            )
        } else {
            HybridSynthesis(
                text = buildString {
                    append("LOLA found conflicting provider outputs and will not silently choose one.\n\n")
                    append("Local (").append(local.provider).append("): ").append(localText)
                    append("\n\nExternal (").append(external.provider).append("): ").append(externalText)
                },
                state = HybridEvidenceState.CONTRADICTION,
                providers = listOf(local.provider, external.provider),
                needsRecheck = true,
            )
        }
    }

    private fun normalized(text: String): String = text
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
}
