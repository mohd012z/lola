package com.msa.lola.brain

import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LolaToolRegistry: the REAL lola tools the cloud model can call.
 * Pure JVM — a fake LocalEngine, no network.
 */
class LolaToolRegistryTest {

    private class FakeLocal(
        ready: Boolean = true,
        private val canned: String = "local answer",
    ) : LocalEngine {
        override val id = "fake-local"
        override val isLocal = true
        var up = ready
        var questions: List<String> = emptyList()
        var observedToken: Cancellation? = null
        override suspend fun health() = ProviderHealth(up, "fake local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            questions = listOf(r.prompt)
            observedToken = cancellation
            return GenerateResult(canned, id, local = true)
        }
    }

    @Test fun `exposes the lola tools local_answer and recall`() {
        val reg = LolaToolRegistry(FakeLocal(), ConversationMemory()).build()
        val names = reg.specs().map { it.name }
        assertTrue(names.contains("local_answer"))
        assertTrue(names.contains("recall"))
        assertTrue(reg.has("local_answer"))
        assertTrue(reg.has("recall"))
    }

    @Test fun `local_answer delegates to the on-device engine`() {
        val local = FakeLocal(canned = "42")
        val reg = LolaToolRegistry(local, ConversationMemory()).build()
        val r = reg.execute("local_answer", """{"question":"what is 6*7?"}""")
        assertTrue(r.ok)
        assertEquals("42", r.output)
        // the question reached the local engine
        assertEquals(listOf("what is 6*7?"), local.questions)
    }

    @Test fun `local_answer reports when the engine is not ready`() {
        val reg = LolaToolRegistry(FakeLocal(ready = false), ConversationMemory()).build()
        val r = reg.execute("local_answer", """{"question":"hi"}""")
        assertTrue(r.ok) // a tool result, not a throw
        assertEquals("local engine not ready", r.output)
    }

    @Test fun `local_answer empty question is a result not a throw`() {
        val reg = LolaToolRegistry(FakeLocal(), ConversationMemory()).build()
        val r = reg.execute("local_answer", """{}""")
        assertTrue(r.ok)
        assertEquals("empty question", r.output)
    }

    @Test fun `recall returns the bounded conversation memory`() {
        val memory = ConversationMemory(maxTurns = 4)
        memory.remember("user", "first question")
        memory.remember("assistant", "first answer")
        val reg = LolaToolRegistry(FakeLocal(), memory).build()
        val r = reg.execute("recall", """{"hint":"next"}""")
        assertTrue(r.ok)
        assertTrue(r.output.contains("first question"))
        assertTrue(r.output.contains("first answer"))
        assertFalse(r.output.isBlank())
    }

    @Test fun `local_answer passes the parent token into GGUF generation`() {
        val local = FakeLocal()
        val token = Cancellation()
        val registry = LolaToolRegistry(local, ConversationMemory()).build()
        val result = registry.execute("local_answer", """{"question":"hello"}""", token)
        assertTrue(result.ok)
        assertTrue(local.observedToken === token)
    }
}
