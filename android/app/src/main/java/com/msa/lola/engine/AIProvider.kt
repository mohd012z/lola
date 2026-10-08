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

    /**
     * P45 (thread P19E): every request carries a [Cancellation] token. The default
     * keeps callers source-compatible; the controller passes the per-session token
     * so Stop / model-switch / screen-close can cancel an in-flight generation.
     */
    suspend fun generate(request: GenerateRequest, cancellation: Cancellation = Cancellation.NONE): GenerateResult
}
