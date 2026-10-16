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
     * string-collapsed [contextFor] blob.
     *
     * NOTE (Phase A): the controller remembers the current user turn BEFORE
     * calling `answer`, so the LAST retained turn is usually the current
     * prompt itself. Callers that append the prompt as the final `messages[]`
     * entry (e.g. [BrainToolAgent]) must drop that trailing identical turn to
     * avoid sending it twice — the `nextUserMessage` param is the hint for
     * that comparison.
     */
    @Synchronized
    fun historyFor(nextUserMessage: String): List<ConversationTurn> {
        require(nextUserMessage.trim().isNotEmpty()) { "nextUserMessage must not be blank" }
        return turns.toList()
    }
}