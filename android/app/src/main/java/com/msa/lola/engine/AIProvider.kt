package com.msa.lola.engine

/**
 * One message for the OpenAI `messages[]` array.
 *
 * `role`/`content` cover the plain chat and multi-turn cases. The two optional
 * fields support tool/function calling:
 *  - `toolCallId` — set on a `role:"tool"` message to bind the result to the
 *    call it answers.
 *  - `toolCalls` — set on a `role:"assistant"` message when the model requested
 *    function calls (its `content` is then empty).
 *
 * Introduced (multi-turn slice) so a request can carry a REAL conversation
 * instead of collapsing history into a single string; extended (tool-calling
 * slice) so the agent loop can rebuild the full message array, tool results
 * included. The brain layer maps its [com.msa.lola.brain.ConversationTurn] onto
 * the role/content fields.
 */
data class ChatMessage(
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val toolCalls: List<ToolCall> = emptyList(),
)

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
    val messages: List<ChatMessage> = emptyList(),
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