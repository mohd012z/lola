package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FreeProvidersTest {
    private val groq = FreeProviders.preset("groq", "test-key")
    private val router = FreeProviders.preset("openrouter", "test-key")
    @Test fun exactEndpointsAndFreeRouter() {
        val client = ChatClient()
        assertEquals("https://api.groq.com/openai/v1/chat/completions", groq.baseUrl + client.endpointPath(groq))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", router.baseUrl + client.endpointPath(router))
        assertEquals("openrouter/free", router.model)
        val gemini = FreeProviders.preset("gemini", "test-key")
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", gemini.baseUrl + client.endpointPath(gemini))
        val cf = FreeProviders.preset("cloudflare", "test-key", "a".repeat(32))
        assertTrue(cf.baseUrl.endsWith("/ai/v1"))
        assertTrue(runCatching { FreeProviders.preset("unknown", "test-key") }.isFailure)
        assertTrue(runCatching { FreeProviders.preset("cloudflare", "test-key", "../bad") }.isFailure)
        assertTrue(runCatching { FreeProviders.preset("groq", "") }.isFailure)
    }
    @Test fun failoverAndCooldown() {
        val calls = mutableListOf<String>()
        var clock = 1000L
        val fake = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                calls += p.id
                if (p.id == "groq") throw ChatClient.ChatError("HTTP 429", 429, 10)
                return "answer"
            }
        }
        val auto = FreeFailoverClient({ listOf(router, groq) }, fake, { clock })
        val msgs = listOf(ChatMessage("user", "hello"))
        assertEquals("answer", auto.complete(FreeProviders.virtual, msgs))
        assertEquals(listOf("groq", "openrouter"), calls)
        calls.clear()
        assertEquals("answer", auto.complete(FreeProviders.virtual, msgs))
        assertEquals(listOf("openrouter"), calls)
        clock += 10001
        calls.clear()
        auto.complete(FreeProviders.virtual, msgs)
        assertEquals(listOf("groq", "openrouter"), calls)
    }
    @Test fun noCredentialsNeverCallsTransport() {
        val fake = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String = error("unexpected network")
        }
        val auto = FreeFailoverClient({ emptyList() }, fake)
        assertTrue(runCatching { auto.complete(FreeProviders.virtual, emptyList()) }.exceptionOrNull() is ChatClient.ChatError)
    }
    @Test fun autoModePreservesManualSettings() {
        val dir = Files.createTempDirectory("free-store").toFile()
        try {
            val store = ProviderStore(dir)
            store.save(Provider("manual", "manual", "https://example.test", "key", "model", true))
            store.setAutoFree(true)
            assertEquals(FreeProviders.AUTO_ID, ProviderStore(dir).active?.id)
            assertTrue(store.get("manual")!!.enabled)
            store.setAutoFree(false)
            assertEquals("manual", store.active?.id)
        } finally { dir.deleteRecursively() }
    }
}
