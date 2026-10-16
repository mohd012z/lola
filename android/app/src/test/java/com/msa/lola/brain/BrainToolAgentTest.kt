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

    // ── Phase B: answer quality — the planner now gets a system prompt ──────
    // Before this slice the cloud was handed the bare user message + two thin
    // tool schemas; the first round's messages[] started with the user turn.
    // Now it must start with a system message carrying the planner prompt, so
    // tool usage is guided, not model-default luck.
    @Test fun `first round carries the planner system prompt`() {
        val cloud = ScriptedCloud(text("ok, done"))
        runBlocking { BrainToolAgent(cloud, FakeLocal()).answer("hello") }
        val first = cloud.seen[0].messages
        assertEquals("system", first.first().role)
        // the prompt is the single source of truth — it names both tools and
        // the 'answer directly' rule (so a future edit that drops the guidance
        // fails here, not in production).
        assertTrue(first.first().content.contains("local_answer"))
        assertTrue(first.first().content.contains("recall"))
        assertTrue(first.first().content.contains("Answer directly"))
        // the user prompt is still present (not replaced by the system msg)
        assertTrue(first.any { it.role == "user" && it.content == "hello" })
    }

    // ── Phase B: the cloud gets multi-turn context ──────────────────────────
    // Prior turns (the shared ConversationMemory) are sent as real messages[]
    // BEFORE the current user turn — and the current prompt is NOT duplicated
    // (the controller remembers it first, so the trailing identical turn is
    // dropped). This is what makes the agent actually have memory.
    @Test fun `prior turns reach the cloud without duplicating the current prompt`() {
        val memory = ConversationMemory()
        memory.remember("user", "what is my name?")
        memory.remember("assistant", "your name is Fatah")
        // the current prompt (mirrors the controller's Phase A remember-first)
        memory.remember("user", "what did I just ask?")
        val cloud = ScriptedCloud(text("you asked what your name is"))
        runBlocking { BrainToolAgent(cloud, FakeLocal(), memory).answer("what did I just ask?") }
        val msgs = cloud.seen[0].messages
        // history present, in order, before the final user turn
        assertTrue(msgs.any { it.role == "user" && it.content == "what is my name?" })
        assertTrue(msgs.any { it.role == "assistant" && it.content == "your name is Fatah" })
        val firstHistory = msgs.indexOfFirst { it.role == "user" && it.content == "what is my name?" }
        val finalUser = msgs.indexOfLast { it.role == "user" && it.content == "what did I just ask?" }
        assertTrue("history must precede the current prompt", firstHistory in 0 until finalUser)
        // the current prompt appears EXACTLY once (not duplicated by history)
        assertEquals(1, msgs.count { it.role == "user" && it.content == "what did I just ask?" })
    }
}
