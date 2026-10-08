package com.msa.lola.cloud

import com.msa.lola.data.ProviderConfig
import com.msa.lola.engine.AuthenticationFailure
import com.msa.lola.engine.FailureKind
import com.msa.lola.engine.HttpResponse
import com.msa.lola.engine.IntelligenceRouter
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderTransport
import com.msa.lola.engine.RoutingMode
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * P42 — ProviderFactory is the single construction point (architecture §5), with a
 * ProviderTransport seam so the "configured provider actually answers a chat" proof
 * runs on the JVM (architecture §10, P19C). No network, no model calls.
 */
class ProviderFactoryTest {

    /** Fake transport: records the POST, returns a canned OpenAI-style body. */
    private class FakeTransport(private val code: Int = 200, private val content: String = "cloud-answer") : ProviderTransport {
        var postedUrl: String? = null
        var postedBody: String? = null
        var authHeader: String? = null
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            postedUrl = url
            postedBody = body
            authHeader = headers["Authorization"]
            return HttpResponse(code, JSONObject().put("choices",
                org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", content))))
                .toString())
        }
    }

    @Test fun `configured provider answers a chat via the transport seam`() {
        val t = FakeTransport()
        val p = ProviderFactory(t).create(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", true), "tok-1")!!
        val res = runBlocking { p.generate(com.msa.lola.engine.GenerateRequest(prompt = "hi")) }
        assertEquals("cloud-answer", res.text)
        assertEquals("openai", res.provider)
        assertFalse(res.local)
        assertEquals("https://api.openai.com/v1/chat/completions", t.postedUrl)
        assertEquals("Bearer tok-1", t.authHeader)
        val payload = JSONObject(t.postedBody!!)
        assertEquals("gpt-4o-mini", payload.getString("model"))
    }

    @Test fun `blank token is skipped`() {
        val p = ProviderFactory(FakeTransport()).create(ProviderConfig("a", "https://x", "m", true), "")
        assertNull(p)
    }

    @Test fun `disabled provider is skipped`() {
        val p = ProviderFactory(FakeTransport()).create(ProviderConfig("a", "https://x", "m", false), "tok")
        assertNull(p)
    }

    @Test fun `non-https base url is skipped`() {
        val p = ProviderFactory(FakeTransport()).create(ProviderConfig("a", "http://insecure", "m", true), "tok")
        assertNull(p)
    }

    @Test fun `build emits only injectable providers`() {
        val configs = listOf(
            ProviderConfig("ok", "https://ok", "m", true),
            ProviderConfig("nohttps", "http://x", "m", true),
            ProviderConfig("off", "https://x", "m", false),
        )
        val tokens = mapOf("ok" to "t", "nohttps" to "t", "off" to "t")
        val built = ProviderFactory(FakeTransport()).build(configs, tokens)
        assertEquals(listOf("ok"), built.map { it.id })
    }

    @Test fun `provider reports auth failure on 401`() {
        val p = ProviderFactory(FakeTransport(code = 401)).create(ProviderConfig("a", "https://x", "m", true), "bad")!!
        val err = runBlocking {
            try { p.generate(com.msa.lola.engine.GenerateRequest(prompt = "hi")); null }
            catch (e: AuthenticationFailure) { e }
        }
        assertNotNull("a 401 should surface as a typed AuthenticationFailure, not a silent answer", err)
        assertEquals(FailureKind.AuthenticationFailure, err!!.kind)
    }

    /** The P19C end-to-end proof: a factory-built provider injected into the router
     *  ACTUALLY ANSWERS a chat when the local engine is unavailable (AUTO fallback). */
    @Test fun `injected_provider_answers_when_local_unavailable`() {
        val t = FakeTransport(content = "answer-from-cloud")
        val injected = ProviderFactory(t).build(
            listOf(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", true)),
            mapOf("openai" to "tok-1"))
        assertEquals(1, injected.size)

        val localDown = object : LocalEngine {
            override val id = "local"
            override val isLocal = true
            override suspend fun health() = com.msa.lola.engine.ProviderHealth(false, "no model loaded")
            override suspend fun loadModel(path: String) = health()
            override suspend fun unload() {}
            override suspend fun generate(r: com.msa.lola.engine.GenerateRequest, cancellation: com.msa.lola.engine.Cancellation) =
                throw IllegalStateException("local not ready")
        }
        val router = IntelligenceRouter(localDown, injected)
        val res = runBlocking { router.generate(com.msa.lola.engine.GenerateRequest(prompt = "hi"), RoutingMode.AUTO) }
        assertEquals("answer-from-cloud", res.text)
        assertEquals("openai", res.provider)
        assertFalse(res.local)
    }
}
