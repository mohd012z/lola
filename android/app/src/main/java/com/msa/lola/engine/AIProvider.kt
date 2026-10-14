package com.msa.lola.engine

/**
 * One role/content message for the OpenAI `messages[]` array.
 *
 * Introduced so a request can carry a REAL multi-turn conversation (prior
 * user/assistant turns) instead of collapsing the history into a single string.
 * The role is the provider-side role (`system` / `user` / `assistant`); the
 * brain layer maps its [com.msa.lola.brain.ConversationTurn] onto this type.
 */
data class ChatMessage(val role: String, val content: String)

data class GenerateRequest(
    val prompt: String,
    val system: String? = null,
    val history: List<ChatMessage> = emptyList(),
)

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