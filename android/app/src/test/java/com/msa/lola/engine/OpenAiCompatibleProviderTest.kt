package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class OpenAiCompatibleProviderTest {
    @Test fun sendsBearerAuthAndParsesChatCompletion() = runTest {
        var capturedUrl = ""
        var capturedHeaders = emptyMap<String, String>()
        var capturedBody = ""
        val transport = ProviderTransport { url, headers, body ->
            capturedUrl = url
            capturedHeaders = headers
            capturedBody = body
            HttpResponse(200, """{"choices":[{"message":{"content":"answer"}}]}""")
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
        assertTrue(capturedBody.contains("""\"model\":\"model-x\""""))
        assertTrue(capturedBody.contains("""\"role\":\"user\""""))
    }

    @Test fun providerErrorDoesNotLeakKey() = runTest {
        val provider = OpenAiCompatibleProvider(
            ExternalProviderConfig("cloud", "https://example.test/v1", "model", "super-secret"),
            ProviderTransport { _, _, _ -> HttpResponse(401, "bad key") },
        )
        val ex = assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { provider.generate(GenerateRequest("hello")) }
        }
        assertFalse(ex.message.orEmpty().contains("super-secret"))
        assertTrue(ex.message.orEmpty().contains("401"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInsecureHttpEndpoint() {
        ExternalProviderConfig("cloud", "http://example.test/v1", "model", "key")
    }
}
