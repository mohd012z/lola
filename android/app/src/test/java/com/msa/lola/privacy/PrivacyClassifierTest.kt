package com.msa.lola.privacy

import kotlinx.coroutines.runBlocking
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.IntelligenceRouter
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.LocalPreferred
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.RoutingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P44 — the AUTO privacy classifier (architecture §3.4). Pure, deterministic,
 * no Android, no network, no model calls. Proves the rule categories AND the
 * router integration: a sensitive prompt with local down in AUTO is a controlled
 * LocalPreferred (never a silent cloud upload); a normal prompt keeps cloud-fallback.
 */
class PrivacyClassifierTest {
    private val c = PrivacyClassifier()

    private fun sensitive(prompt: String): Boolean =
        c.classify(prompt) is PrivacySensitivity.Sensitive
    private fun normal(prompt: String): Boolean =
        c.classify(prompt) is PrivacySensitivity.Normal
    private fun reasons(prompt: String): List<String> =
        (c.classify(prompt) as? PrivacySensitivity.Sensitive)?.reasons ?: emptyList()

    // ── rule categories (architecture §3.4) ────────────────────────────────────
    @Test fun credential_shaped_string_is_sensitive() {
        assertTrue(sensitive("my api_key is sk-abcdef123456"))
        assertTrue(sensitive("the password for the box is hunter2"))
        assertTrue(sensitive("access token: eyJhbGciOiJIUzI1NiJ9.payload.sig"))
        assertTrue("reasons are reported for the UI", "credential-api-key" in reasons("api_key here"))
    }

    @Test fun device_path_is_sensitive() {
        assertTrue(sensitive("read /storage/emulated/0/Documents/note.txt"))
        assertTrue(sensitive("the file at /Users/fatah/secret/notes.md"))
        assertTrue(sensitive("C:\\Users\\fatah\\AppData\\local"))
    }

    @Test fun private_document_is_sensitive() {
        assertTrue(sensitive("my medical diagnosis last week was concerning"))
        assertTrue(sensitive("the bank account number and salary"))
        assertTrue(sensitive("show my national identity card scan"))
    }

    @Test fun local_db_content_is_sensitive() {
        assertTrue(sensitive("the table users contains 40 rows in the local database"))
        assertTrue(sensitive("what does chat.db hold?"))
    }

    @Test fun normal_prompt_is_not_sensitive() {
        assertTrue(normal("what is the weather like today?"))
        assertTrue(normal("explain how a sorting algorithm works"))
        assertTrue(normal("write a haiku about the sea"))
        assertTrue(normal("the capital of France is Paris"))
    }

    @Test fun no_rule_is_empty_and_normal() {
        assertEquals(emptyList<String>(), c.matchedRules("hello there friend"))
        assertTrue(c.classify("hello there friend") is PrivacySensitivity.Normal)
    }

    // ── router integration: sensitive + local-down + AUTO → LocalPreferred ─────
    private class Local(ready: Boolean) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        var up = ready
        override suspend fun health() = ProviderHealth(up, "local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation = Cancellation.NONE): GenerateResult {
            if (!up) throw IllegalStateException("down")
            return GenerateResult("local:${r.prompt}", id, local = true)
        }
    }

    private class Cloud(val answer: String = "cloud") : AIProvider {
        override val id = "cloud"
        override val isLocal = false
        var posts = 0
        override suspend fun health() = ProviderHealth(true, "up")
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation = Cancellation.NONE): GenerateResult {
            posts++
            return GenerateResult(answer, id, local = false)
        }
    }

    @Test fun sensitive_prompt_local_down_auto_never_uploads() = runBlocking {
        val cloud = Cloud()
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        try {
            router.generate(GenerateRequest(prompt = "my password is hunter2"), RoutingMode.AUTO)
            assertTrue("sensitive prompt must not silently upload", false)
        } catch (e: LocalPreferred) {
            assertTrue("the reason is surfaced", e.message!!.contains("password"))
        }
        assertEquals("zero cloud posts for a sensitive prompt with local down", 0, cloud.posts)
    }

    @Test fun normal_prompt_local_down_auto_falls_back_to_cloud() = runBlocking {
        val cloud = Cloud("the answer is 42")
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        val res = router.generate(GenerateRequest(prompt = "what is twice 21"), RoutingMode.AUTO)
        assertEquals("the answer is 42", res.text)
        assertEquals("a normal prompt keeps the AUTO cloud-fallback", 1, cloud.posts)
    }

    @Test fun local_ready_serves_sensitive_without_cloud() = runBlocking {
        val cloud = Cloud()
        val local = Local(ready = true)
        val router = IntelligenceRouter(local, listOf(cloud))
        val res = router.generate(GenerateRequest(prompt = "my medical diagnosis"), RoutingMode.AUTO)
        assertEquals("local", res.provider)
        assertEquals("when local is ready, a sensitive prompt is served local-first", 0, cloud.posts)
    }
}
