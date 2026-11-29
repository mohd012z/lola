package com.msa.lola.engine

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ToolCallAgent execute-and-retry loop (pure JVM, scripted provider, no network).
 */
class ToolCallAgentTest {

    /** A scripted provider: returns canned results in order, records each request. */
    private class ScriptedProvider(vararg val canned: GenerateResult) : AIProvider {
        override val id = "scripted"
        override val isLocal = false
        var index = 0
        var requests = 0
        val seen: MutableList<GenerateRequest> = mutableListOf()
        override suspend fun health() = ProviderHealth(true, "scripted")
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            requests++
            seen.add(r)
            return canned[index++ % canned.size]
        }
    }

    private fun textResult(s: String) = GenerateResult(s, "scripted", local = false)
    private fun toolResult(name: String, args: String, id: String) =
        GenerateResult("", "scripted", local = false, toolCalls = listOf(ToolCall(id, name, args)))

    @Test fun `final text answer completes in one round`() = runTest {
        val p = ScriptedProvider(textResult("The answer is 42"))
        val res = ToolCallAgent().run("answer", p, ToolRegistry.builtIns())
        assertEquals("DONE", res.status)
        assertEquals(1, res.rounds)
        assertEquals("The answer is 42", res.text)
        assertEquals(1, p.requests)
        assertTrue(res.toolCalls.isEmpty())
    }

    @Test fun `executes a tool then answers on the next round`() = runTest {
        val p = ScriptedProvider(
            toolResult("multiply", """{"a":27,"b":43}""", "call_1"),
            textResult("27 x 43 is 1161"),
        )
        val res = ToolCallAgent().run("what is 27*43", p, ToolRegistry.builtIns())
        assertEquals("DONE", res.status)
        assertEquals(2, res.rounds)
        assertEquals("27 x 43 is 1161", res.text)
        assertEquals(1, res.toolCalls.size)
        assertEquals("multiply", res.toolCalls[0].name)
        // The second request must carry the assistant tool-call message AND the
        // bound tool result message (the execute-and-retry replay).
        val second = p.seen[1]
        assertTrue(second.messages.isNotEmpty())
        val assistant = second.messages.first { it.role == "assistant" && it.toolCalls.isNotEmpty() }
        assertEquals("call_1", assistant.toolCalls[0].id)
        val toolMsg = second.messages.first { it.role == "tool" }
        assertEquals("call_1", toolMsg.toolCallId)
        assertEquals("1161", toolMsg.content)
    }

    @Test fun `stops at max rounds when the model keeps calling tools`() = runTest {
        val p = ScriptedProvider(
            toolResult("multiply", """{"a":1,"b":1}""", "c1"),
            toolResult("multiply", """{"a":1,"b":1}""", "c2"),
            toolResult("multiply", """{"a":1,"b":1}""", "c3"),
        )
        val res = ToolCallAgent(maxRounds = 3).run("loop", p, ToolRegistry.builtIns())
        assertEquals("MAX_ROUNDS", res.status)
        assertEquals(3, res.rounds)
        assertEquals(3, res.toolCalls.size)
    }

    @Test fun `a cancelled token stops the loop before it starts`() = runTest {
        val p = ScriptedProvider(textResult("never reached"))
        val c = Cancellation()
        c.cancel()
        val res = ToolCallAgent().run("hi", p, ToolRegistry.builtIns(), cancellation = c)
        assertEquals("CANCELLED", res.status)
        assertEquals(0, res.rounds)
        assertEquals(0, p.requests)
    }

    @Test fun `an unknown tool error is fed back and the model still concludes`() = runTest {
        // Round 1: model calls a tool the registry does NOT have.
        // Round 2: model (scripted) answers from what it has.
        val p = ScriptedProvider(
            toolResult("mystery", """{"x":1}""", "c1"),
            textResult("I don't have that tool."),
        )
        val res = ToolCallAgent().run("use mystery", p, ToolRegistry.builtIns())
        assertEquals("DONE", res.status)
        assertEquals(2, res.rounds)
        // The tool result message must carry the unknown-tool error string.
        val second = p.seen[1]
        val toolMsg = second.messages.first { it.role == "tool" }
        assertTrue(toolMsg.content.contains("unknown tool"))
    }

    @Test fun `transcript ends with the assistant final message`() = runTest {
        val p = ScriptedProvider(
            toolResult("add", """{"a":1,"b":1}""", "c1"),
            textResult("2"),
        )
        val res = ToolCallAgent().run("1+1", p, ToolRegistry.builtIns())
        val last = res.transcript.last()
        assertEquals("assistant", last.role)
        assertEquals("2", last.content)
        // and it must contain the user message first
        assertEquals("user", res.transcript.first { it.role == "user" }.role)
        assertFalse(res.transcript.isEmpty())
    }

    // ---- Phase A: live progress events (UI shows "round N • tool X" live) ----

    @Test fun `emits a round event per provider round and tool events per call`() = runTest {
        val p = ScriptedProvider(
            toolResult("multiply", """{"a":27,"b":43}""", "call_1"),
            textResult("1161"),
        )
        val events = mutableListOf<AgentEvent>()
        ToolCallAgent().run("what is 27*43", p, ToolRegistry.builtIns()) { events.add(it) }
        val phases = events.map { it.phase }
        assertEquals(listOf("ROUND", "TOOL_CALL", "TOOL_RESULT", "ROUND"), phases)
        val call = events.first { it.phase == "TOOL_CALL" }
        assertEquals(1, call.round)
        assertEquals("multiply", call.tool)
        assertTrue(call.detail.orEmpty().contains("27"))
        val result = events.first { it.phase == "TOOL_RESULT" }
        assertTrue(result.detail.orEmpty().startsWith("ok("))
    }

    @Test fun `a failing tool reports its error in the result event`() = runTest {
        val p = ScriptedProvider(
            toolResult("multiply", """{"a":27}""", "c1"),
            textResult("nope"),
        )
        val events = mutableListOf<AgentEvent>()
        ToolCallAgent().run("bad args", p, ToolRegistry.builtIns()) { events.add(it) }
        val result = events.first { it.phase == "TOOL_RESULT" }
        assertEquals("multiply", result.tool)
        assertTrue(result.detail.orEmpty().startsWith("error:"))
    }

    @Test fun `a null event callback keeps the prior behavior byte for byte`() = runTest {
        val p = ScriptedProvider(textResult("hi"))
        val res = ToolCallAgent().run("hi", p, ToolRegistry.builtIns()) // onEvent = null
        assertEquals("DONE", res.status)
        assertEquals(1, res.rounds)
        assertEquals("hi", res.text)
    }

    @Test fun duplicate_batch_runs_no_tools() = runTest {
        var count = 0
        val registry = ToolRegistry().register(ToolSpec("count", "test", "{}"), ToolHandler { count++; "ok" })
        val call = ToolCall("same", "count", "{}")
        val p = ScriptedProvider(GenerateResult("", "scripted", false, toolCalls = listOf(call, call)))
        val result = ToolCallAgent().run("test", p, registry, cancellation = Cancellation())
        assertEquals("DUPLICATE_TOOL_CALL", result.status)
        assertEquals(0, count)
        assertTrue(result.toolCalls.isEmpty())
    }

    @Test fun oversized_batch_runs_no_tools() = runTest {
        var count = 0
        val registry = ToolRegistry().register(ToolSpec("count", "test", "{}"), ToolHandler { count++; "ok" })
        val calls = (1..17).map { ToolCall(it.toString(), "count", "{}") }
        val p = ScriptedProvider(GenerateResult("", "scripted", false, toolCalls = calls))
        val result = ToolCallAgent().run("test", p, registry, cancellation = Cancellation())
        assertEquals("TOOL_BUDGET_EXCEEDED", result.status)
        assertEquals(0, count)
    }

    @Test fun stop_after_first_tool_prevents_second() = runTest {
        val token = Cancellation()
        var count = 0
        val registry = ToolRegistry().register(ToolSpec("count", "test", "{}"), ToolHandler { count++; token.cancel(); "ok" })
        val p = ScriptedProvider(GenerateResult("", "scripted", false, toolCalls = listOf(ToolCall("1", "count", "{}"), ToolCall("2", "count", "{}"))))
        val result = ToolCallAgent().run("test", p, registry, cancellation = token)
        assertEquals("CANCELLED", result.status)
        assertEquals(1, count)
        assertEquals(1, result.toolCalls.size)
    }

    @Test fun stop_in_call_event_prevents_execution() = runTest {
        val token = Cancellation()
        var count = 0
        val registry = ToolRegistry().register(ToolSpec("count", "test", "{}"), ToolHandler { count++; "ok" })
        val p = ScriptedProvider(toolResult("count", "{}", "1"))
        val result = ToolCallAgent().run("test", p, registry, cancellation = token) {
            if (it.phase == "TOOL_CALL") token.cancel()
        }
        assertEquals("CANCELLED", result.status)
        assertEquals(0, count)
    }
}
