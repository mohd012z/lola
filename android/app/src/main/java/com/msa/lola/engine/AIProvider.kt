package com.msa.lola.engine

/**
 * One role/content message for the OpenAI `messages[]` array.
 *
 * Introduced so a request can carry a REAL multi-turn conversation (prior
 * user/assistant turns) instead of collapsing history into a single string.
 * The role is the provider-side role (`system` / `user` / `assistant`); the
 * brain layer maps its [com.msa.lola.brain.ConversationTurn] onto this type.
 */
data class ChatMessage(val role: String, val content: String)

/**
 * A callable function the model may invoke (OpenAI `tools[]` entry).
 *
 * `parameters` is a JSON-Schema object describing the arguments; the provider
 * serializes it verbatim into the request's `tools` array. Verified live against
 * Minda (2026-10-14/15): the model returns `finish_reason: tool_calls` with the
 * arguments as a JSON string.
 */
data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: String,
) {
    init {
        require(name.isNotBlank()) { "tool name must not be blank" }
    }
}

/**
 * One function call requested by the model. `arguments` is the raw JSON string
 * exactly as the provider emitted it (parsed by the caller, not here — the
 * engine layer stays stdlib/`org.json`-free at the type level).
 */
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: String,
) {
    init {
        require(name.isNotBlank()) { "tool call name must not be blank" }
    }
}

data class GenerateRequest(
    val prompt: String,
    val system: String? = null,
    val history: List<ChatMessage> = emptyList(),
    val tools: List<ToolSpec> = emptyList(),
)

data class GenerateResult(
    val text: String,
    val provider: String,
    val local: Boolean,
    val evidenceState: String = "UNVERIFIED",
    val provenance: List<String> = listOf(provider),
    val needsRecheck: Boolean = true,
    val toolCalls: List<ToolCall> = emptyList(),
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