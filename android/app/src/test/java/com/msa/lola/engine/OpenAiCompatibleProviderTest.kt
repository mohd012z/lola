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
}
