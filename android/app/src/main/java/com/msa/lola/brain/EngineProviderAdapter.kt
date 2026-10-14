package com.msa.lola.brain

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.ChatMessage
import com.msa.lola.engine.GenerateRequest
import kotlinx.coroutines.runBlocking

/**
 * P42 — converges the two parallel provider abstractions (architecture §8).
 *
 * `brain.ExternalProvider` (sync, used by BrainOrchestrator) adapts an
 * `engine.AIProvider` (suspend, the router's abstraction) so the brain layer
 * stops defaulting to [UnavailableExternalProvider] once real cloud injection
 * exists. While no provider is configured, callers keep passing
 * UnavailableExternalProvider — this adapter changes nothing for them.
 *
 * `isReady` is honest: it reflects the provider's health, not the existence of
 * a config (the P19D state machine will sharpen this further).
 */
class EngineProviderAdapter(
    private val provider: AIProvider,
    private val defaultConfidence: Double = 0.6,
) : ExternalProvider {
    override val name: String = provider.id

    override fun isReady(): Boolean =
        runBlocking { provider.health().ready }

    override fun complete(request: ExternalBrainRequest): ExternalBrainResponse =
        runBlocking {
            // Real multi-turn: prior structured turns become the provider's
            // messages[] history (each as its own role/content entry) and the
            // current prompt is the final user message. The string `context`
            // still feeds the local path; when history is empty the provider
            // falls back to the legacy [system=context] + user shape, so
            // callers that don't pass history are unchanged.
            val history = request.history.map { ChatMessage(it.role, it.content) }
            val system = if (history.isEmpty()) request.context.takeIf { it.isNotBlank() } else null
            val result = provider.generate(GenerateRequest(prompt = request.prompt, system = system, history = history))
            val confidence = defaultConfidence.coerceIn(0.0, 1.0)
            ExternalBrainResponse(
                text = result.text,
                provider = result.provider,
                confidence = confidence,
            )
        }
}