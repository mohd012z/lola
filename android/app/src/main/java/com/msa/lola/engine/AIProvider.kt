package com.msa.lola.engine

data class GenerateRequest(val prompt: String, val system: String? = null)

data class GenerateResult(
    val text: String,
    val provider: String,
    val local: Boolean,
    val evidenceState: String = "UNVERIFIED",
    val provenance: List<String> = listOf(provider),
    val needsRecheck: Boolean = true,
)

data class ProviderHealth(val ready: Boolean, val detail: String)

interface AIProvider {
    val id: String
    val isLocal: Boolean
    suspend fun health(): ProviderHealth
    suspend fun generate(request: GenerateRequest): GenerateResult
}
