package com.msa.lola.brain

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.ProviderHealth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * P42 — brain/engine convergence (architecture §8): the adapter wraps an
 * engine.AIProvider so the brain layer can use an injected cloud provider
 * instead of defaulting to UnavailableExternalProvider. Pure JVM, no network.
 */
class EngineProviderAdapterTest {

    private class FakeAIProvider(ready: Boolean = true) : AIProvider {
        override val id = "fake-ai"
        override val isLocal = false
        val up = ready
        var lastRequest: GenerateRequest? = null
        override suspend fun health(): ProviderHealth = ProviderHealth(up, "fake")
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            lastRequest = r
            return GenerateResult("ai:${r.prompt}", id, local = false)
        }
    }

    @Test fun `isReady reflects provider health`() {
        assertTrue(EngineProviderAdapter(FakeAIProvider(true)).isReady())
        assertFalse(EngineProviderAdapter(FakeAIProvider(false)).isReady())
    }

    @Test fun `complete maps the AIProvider result`() {
        val resp = EngineProviderAdapter(FakeAIProvider()).complete(
            ExternalBrainRequest(prompt = "q", context = "ctx"))
        assertEquals("ai:q", resp.text)
        assertEquals("fake-ai", resp.provider)
        assertTrue(resp.confidence in 0.0..1.0)
    }

    @Test fun `name mirrors the provider id`() {
        assertEquals("fake-ai", EngineProviderAdapter(FakeAIProvider()).name)
    }

    @Test fun `unavailable placeholder stays fail-closed`() {
        val u = UnavailableExternalProvider("external")
        assertFalse(u.isReady())
        assertThrows(IllegalStateException::class.java) { u.complete(ExternalBrainRequest("p", "c")) }
    }

    @Test fun `history maps to provider messages and suppresses legacy system`() {
        val fake = FakeAIProvider()
        val resp = EngineProviderAdapter(fake).complete(
            ExternalBrainRequest(
                prompt = "follow-up",
                context = "ctx",
                history = listOf(
                    ConversationTurn("user", "first q"),
                    ConversationTurn("assistant", "first a"),
                ),
            )
        )
        assertEquals("ai:follow-up", resp.text)
        val sent = fake.lastRequest!!
        // structured turns become the provider's messages[] history, in order
        assertEquals(2, sent.history.size)
        assertEquals("user", sent.history[0].role)
        assertEquals("first q", sent.history[0].content)
        assertEquals("assistant", sent.history[1].role)
        assertEquals("first a", sent.history[1].content)
        // with history present the string `context` is NOT also sent as `system`
        // (that would double-send the conversation to the model)
        assertNull(sent.system)
    }

    @Test fun `empty history falls back to legacy system from context`() {
        val fake = FakeAIProvider()
        EngineProviderAdapter(fake).complete(ExternalBrainRequest(prompt = "q", context = "ctx"))
        val sent = fake.lastRequest!!
        assertTrue(sent.history.isEmpty())
        assertEquals("ctx", sent.system)
    }
}