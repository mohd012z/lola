package com.msa.lola.brain

import com.msa.lola.engine.ToolCall
import com.msa.lola.engine.ToolSpec

data class ExternalBrainRequest(
    val prompt: String,
    val context: String,
    val history: List<ConversationTurn> = emptyList(),
    val tools: List<ToolSpec> = emptyList(),
) {
    init {
        require(prompt.isNotBlank()) { "prompt must not be blank" }
        require(context.isNotBlank()) { "context must not be blank" }
    }
}

data class ExternalBrainResponse(
    val text: String,
    val provider: String,
    val confidence: Double,
    val toolCalls: List<ToolCall> = emptyList(),
) {
    init {
        require(text.isNotBlank()) { "response text must not be blank" }
        require(provider.isNotBlank()) { "provider must not be blank" }
        require(confidence in 0.0..1.0) { "confidence must be between 0 and 1" }
    }
}

interface ExternalProvider {
    val name: String
    fun isReady(): Boolean
    fun complete(request: ExternalBrainRequest): ExternalBrainResponse
}

/**
 * Safe placeholder used when no external provider has been configured.
 * It deliberately fails closed so local LOLA operation never depends on a
 * network service or an API credential embedded in the APK.
 */
class UnavailableExternalProvider(
    override val name: String
) : ExternalProvider {
    init { require(name.isNotBlank()) { "provider name must not be blank" } }

    override fun isReady(): Boolean = false

    override fun complete(request: ExternalBrainRequest): ExternalBrainResponse {
        throw IllegalStateException("External provider '$name' is not configured")
    }
}