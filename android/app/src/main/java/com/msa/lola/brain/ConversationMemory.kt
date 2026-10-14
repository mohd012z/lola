package com.msa.lola.brain

data class ConversationTurn(val role: String, val content: String)

/**
 * Small, bounded working memory owned by LOLA rather than an external provider.
 * Long-term persistence is intentionally a separate layer.
 */
class ConversationMemory(private val maxTurns: Int = 12) {
    init { require(maxTurns > 0) { "maxTurns must be positive" } }

    private val turns = ArrayDeque<ConversationTurn>()

    @Synchronized
    fun remember(role: String, content: String) {
        val cleanRole = role.trim().lowercase()
        val cleanContent = content.trim()
        require(cleanRole in setOf("system", "user", "assistant", "tool")) { "Unsupported role" }
        if (cleanContent.isEmpty()) return
        turns.addLast(ConversationTurn(cleanRole, cleanContent))
        while (turns.size > maxTurns) turns.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<ConversationTurn> = turns.toList()

    @Synchronized
    fun clear() = turns.clear()

    @Synchronized
    fun contextFor(nextUserMessage: String): String {
        val next = nextUserMessage.trim()
        require(next.isNotEmpty()) { "nextUserMessage must not be blank" }
        return buildString {
            turns.forEach { turn ->
                append(turn.role).append(": ").append(turn.content).append('\n')
            }
            append("user: ").append(next)
        }
    }

    /**
     * Structured history for the provider's real `messages[]` array: every
     * retained turn as its own (role, content) pair, in order. This is what the
     * brain hands to [com.msa.lola.brain.EngineProviderAdapter] so the cloud
     * provider receives a genuine multi-turn conversation instead of the
     * string-collapsed [contextFor] blob. The current prompt is NOT included
     * here — it travels as the request's own `prompt` and becomes the final
     * user message.
     */
    @Synchronized
    fun historyFor(nextUserMessage: String): List<ConversationTurn> {
        require(nextUserMessage.trim().isNotEmpty()) { "nextUserMessage must not be blank" }
        return turns.toList()
    }
}