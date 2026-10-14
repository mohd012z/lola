package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class OpenAiCompatibleProviderTest {
    @Test fun sendsBearerAuthAndParsesChatCompletion() = runTest {
        var capturedUrl = ""
        var capturedHeaders = emptyMap<String, String>()
        var capturedBody = ""
        val transport = object : ProviderTransport {
            override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
                capturedUrl = url
                capturedHeaders = headers
                capturedBody = body
                return HttpResponse(200, """{"choices":[{"message":{"content":"answer"}}]}""")
            }
        }
        val provider = OpenAiCompatibleProvider(
            ExternalProviderConfig("test-cloud", "https://example.test/v1", "model-x", "secret-test-key"),
            transport,
        )
        val result = provider.generate(GenerateRequest("hello", "system"))
        assertEquals("answer", result.text)
        assertEquals("test-cloud", result.provider)
        assertFalse(result.local)
        assertEquals("https://example.test/v1/chat/completions", capturedUrl)
        assertEquals("Bearer secret-test-key", capturedHeaders["Authorization"])
        val json = JSONObject(capturedBody)
        assertEquals("model-x", json.getString("model"))
        val messages = json.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("hello", messages.getJSONObject(1).getString("content"))
    }

    @Test fun providerErrorDoesNotLeakKey() = runTest {
        val provider = OpenAiCompatibleProvider(
            ExternalProviderConfig("cloud", "https://example.test/v1", "model", "super-secret"),
            object : ProviderTransport {
                override fun post(url: String, headers: Map<String, String>, body: String) =
                    HttpResponse(401, "bad key")
            },
        )
        // P43: a 401 is a typed AuthenticationFailure (state AUTH_FAILED), and the
        // message names the status, never the token.
        val ex = assertThrows(AuthenticationFailure::class.java) {
            kotlinx.coroutines.runBlocking { provider.generate(GenerateRequest("hello")) }
        }
        assertFalse(ex.message.orEmpty().contains("super-secret"))
        assertTrue(ex.message.orEmpty().contains("401"))
        assertEquals(ProviderState.AUTH_FAILED, provider.state)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInsecureHttpEndpoint() {
        ExternalProviderConfig("cloud", "http://example.test/v1", "model", "key")
    }

    @Test fun multiTurnHistoryBecomesMessagesArray() = runTest {
        var capturedBody = ""
        val transport = object : ProviderTransport {
            override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
                capturedBody = body
                return HttpResponse(200, """{"choices":[{"message":{"content":"answer"}}]}""")
            }
        }
        val provider = OpenAiCompatibleProvider(
            ExternalProviderConfig("test-cloud", "https://example.test/v1", "model-x", "secret-test-key"),
            transport,
        )
        // A prior user/assistant exchange, then the current prompt.
        val result = provider.generate(
            GenerateRequest(
                prompt = "follow-up",
                system = "you are lola",
                history = listOf(
                    ChatMessage("user", "first question"),
                    ChatMessage("assistant", "first answer"),
                ),
            )
        )
        assertEquals("answer", result.text)
        val json = JSONObject(capturedBody)
        val messages = json.getJSONArray("messages")
        assertEquals(4, messages.length())
        // order: system, prior user, prior assistant, current user(prompt)
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("you are lola", messages.getJSONObject(0).getString("content"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("first question", messages.getJSONObject(1).getString("content"))
        assertEquals("assistant", messages.getJSONObject(2).getString("role"))
        assertEquals("first answer", messages.getJSONObject(2).getString("content"))
        assertEquals("user", messages.getJSONObject(3).getString("role"))
        assertEquals("follow-up", messages.getJSONObject(3).getString("content"))
    }

    @Test fun emptyHistoryPreservesLegacyTwoMessageShape() = runTest {
        var capturedBody = ""
        val transport = object : ProviderTransport {
            override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
                capturedBody = body
                return HttpResponse(200, """{"choices":[{"message":{"content":"ok"}}]}""")
            }
        }
        val provider = OpenAiCompatibleProvider(
            ExternalProviderConfig("c", "https://example.test/v1", "m", "k"),
            transport,
        )
        provider.generate(GenerateRequest(prompt = "hello", system = "sys"))
        val messages = JSONObject(capturedBody).getJSONArray("messages")
        // no history -> exactly [system, user(prompt)], unchanged from pre-multi-turn
        assertEquals(2, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("hello", messages.getJSONObject(1).getString("content"))
    }
}