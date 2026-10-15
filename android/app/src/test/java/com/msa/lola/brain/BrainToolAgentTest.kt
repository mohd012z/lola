package com.msa.lola.brain

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.ToolCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BrainToolAgent: cloud orchestrates with lola tools, local-only fallback.
 * Pure JVM — scripted cloud provider + fake local engine, no network.
 */
class BrainToolAgentTest {

    private class FakeLocal(
        ready: Boolean = true,
        private val canned: String = "local: 42",
    ) : LocalEngine {
        override val id = "fake-local"
        override val isLocal = true
        var up = ready
        var questions: List<String> = emptyList()
        override suspend fun health() = ProviderHealth(up, "fake local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            questions = listOf(r.prompt)
            return GenerateResult(canned, id, local = true)
        }
    }

    private class ScriptedCloud(
        vararg val canned: GenerateResult,
    ) : AIProvider {
        override val id = "cloud"
        override val isLocal = false
        var up = true
        var index = 0
        var requests = 0
        val seen = mutableListOf<GenerateRequest>()
        override suspend fun health() = ProviderHealth(up, "cloud")
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            requests++
            seen.add(r)
            return canned[index++ % canned.size]
        }
    }

    private fun text(s: String) = GenerateResult(s, "cloud", local = false)
    private fun tool(name: String, args: String, id: String) =
        GenerateResult("", "cloud", local = false, toolCalls = listOf(ToolCall(id, name, args)))

    @Test fun `cloud delegates heavy work to the on-device engine as a tool`() {
        val local = FakeLocal(canned = "1161")
        val cloud = ScriptedCloud(
            tool("local_answer", """{"question":"what is 27*43?"}""", "c1"),
            text("27 x 43 is 1161."),
        )
        val ans = runBlocking { BrainToolAgent(cloud, local).answer("what is 27*43?") }
        assertEquals("cloud", ans.via)
        assertEquals("DONE", ans.status)
        assertEquals(2, ans.rounds)
        assertEquals(1, ans.toolCalls.size)
        assertEquals("local_answer", ans.toolCalls[0].name)
        // the delegated question actually reached the on-device engine
        assertEquals(listOf("what is 27*43?"), local.questions)
        // and the cloud's second request carried the local result back as a tool message
        val second = cloud.seen[1]
        val toolMsg = second.messages.first { it.role == "tool" }
        assertEquals("c1", toolMsg.toolCallId)
        assertEquals("1161", toolMsg.content)
    }

    @Test fun `cloud plain answer with no tools completes in one round`() {
        val cloud = ScriptedCloud(text("just an answer"))
        val ans = runBlocking { BrainToolAgent(cloud, FakeLocal()).answer("hi") }
        assertEquals("cloud", ans.via)
        assertEquals("DONE", ans.status)
        assertEquals(1, ans.rounds)
        assertTrue(ans.toolCalls.isEmpty())
    }

    @Test fun `cloud down answers on-device and never uploads the prompt`() {
        val local = FakeLocal(canned = "served locally")
        val cloud = ScriptedCloud(text("should not be reached"))
        cloud.up = false
        val ans = runBlocking { BrainToolAgent(cloud, local).answer("a sensitive prompt") }
        assertEquals("local", ans.via)
        assertEquals("DONE", ans.status)
        assertEquals(0, ans.rounds)
        assertEquals("served locally", ans.text)
        assertEquals("the prompt must not reach the cloud when it is unavailable", 0, cloud.requests)
    }

    @Test fun `both down is a controlled LOCAL_DOWN not a crash`() {
        val cloud = ScriptedCloud()
        cloud.up = false
        val ans = runBlocking { BrainToolAgent(cloud, FakeLocal(ready = false)).answer("hi") }
        assertEquals("local", ans.via)
        assertEquals("LOCAL_DOWN", ans.status)
        assertTrue(ans.text.isNotBlank())
    }

    @Test fun `a pre-cancelled token stops the run`() {
        val c = Cancellation()
        c.cancel()
        val cloud = ScriptedCloud(text("never reached"))
        val ans = runBlocking { BrainToolAgent(cloud, FakeLocal()).answer("hi", c) }
        assertEquals("CANCELLED", ans.status)
        assertEquals(0, ans.rounds)
        assertEquals(0, cloud.requests)
    }
}
