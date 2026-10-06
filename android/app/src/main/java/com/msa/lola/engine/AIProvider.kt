package com.msa.lola.engine
data class GenerateRequest(val prompt: String, val system: String? = null)
data class GenerateResult(\n    val text: String,\n    val provider: String,\n    val local: Boolean,\n    val evidenceState: String = \"UNVERIFIED\",\n    val provenance: List<String> = listOf(provider),\n    val needsRecheck: Boolean = true,\n)
data class ProviderHealth(val ready: Boolean, val detail: String)
interface AIProvider {
    val id: String
    val isLocal: Boolean
    suspend fun health(): ProviderHealth
    suspend fun generate(request: GenerateRequest): GenerateResult
}
