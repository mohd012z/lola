package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AgentTest {

    /** Stub provider client — returns canned JSON plans / answers. */
    private class StubClient(var planRaw: String, var answerRaw: String = "ok answer") : ChatClient() {
        var lastMessages: List<ChatMessage>? = null
        override fun complete(p: Provider, messages: List<ChatMessage>): String {
            lastMessages = messages
            return if (messages.size == 1 && messages[0].role == "system" &&
                messages[0].content.contains("planning head")) planRaw else answerRaw
        }
    }

    private fun prov(): Provider = Provider("p1", "test", "http://x", "k", "m", true)

    private fun tools(): AgentTools = AgentTools(
        models = { "E1 observed: m1" },
        works = { "E1 observed: w1" },
        sessions = { "E1 observed: s1" },
        status = { "E1 observed: L0..L4" },
        readFile = { "E2 cited-local: file" },
        listFolder = { "E1 observed: folder" },
        readFolderFile = { fid, name -> "E2 cited-local: $fid/$name" }
    )

    @Test
    fun `llm plan executes known tools`() {
        val stub = StubClient("""
            [{"tool":"list_models","args":{},"rationale":"models"},
             {"tool":"read_folder_file","args":{"folder_id":"f1","name":"a.txt"},"rationale":"read"}]
        """.trimIndent())
        val agent = ChatAgent(stub, tools())
        val r = agent.run("read a.txt in folder", "ctx", prov())
        assertEquals("L7:p1", r.source)
        assertEquals(2, r.observations.size)
        assertTrue(r.observations[0].contains("m1"))
        assertTrue(r.observations[1].contains("f1/a.txt"))
        assertTrue(r.answer.contains("ok answer"))
    }

    @Test
    fun `unknown tool is rejected not executed`() {
        val stub = StubClient("""
            [{"tool":"run_shell","args":{"cmd":"rm -rf"},"rationale":"bad"},
             {"tool":"status","args":{},"rationale":"ok"}]
        """.trimIndent())
        val agent = ChatAgent(stub, tools())
        val r = agent.run("x", "ctx", prov())
        assertEquals(1, r.rejected.size)
        assertTrue(r.rejected[0].startsWith("run_shell"))
        assertEquals(1, r.observations.size)
        assertTrue(r.answer.contains("rejected"))
    }

    @Test
    fun `arg validation error becomes rejection`() {
        val stub = StubClient("""
            [{"tool":"read_folder_file","args":{"folder_id":"f1"},"rationale":"missing name"}]
        """.trimIndent())
        val agent = ChatAgent(stub, tools())
        val r = agent.run("x", "ctx", prov())
        assertEquals(1, r.rejected.size)
        assertTrue(r.rejected[0].contains("read_folder_file needs args.name"))
        // no observations -> answer explains the rejection
        assertTrue(r.answer.contains("every proposed step was rejected"))
    }

    @Test
    fun `planner with no usable steps throws`() {
        val stub = StubClient("no json here at all")
        val agent = ChatAgent(stub, tools())
        try {
            agent.run("x", "ctx", prov())
            fail("expected AgentError")
        } catch (e: ChatAgent.AgentError) {
            assertTrue(e.message!!.contains("planner"))
        }
    }

    @Test
    fun `no provider falls back to deterministic L0 plan`() {
        val agent = ChatAgent(StubClient(""), tools())
        val r = agent.run("list models and folders", "ctx", null)
        assertEquals("L0:local", r.source)
        val used = r.plan.map { it.tool }
        assertTrue(used.contains("list_models"))
        assertTrue(used.contains("list_folder"))
        assertTrue(used.contains("status"))
        assertTrue(r.answer.startsWith("[L0 local agent]"))
    }

    @Test
    fun `planner output is treated as data — never executed raw`() {
        // plan embeds a fake tool that looks like status but with an injected name
        val stub = StubClient("""
            [{"tool":"status","args":{"injected":"x\"y"},"rationale":"r"}]
        """.trimIndent())
        val agent = ChatAgent(stub, tools())
        val r = agent.run("x", "ctx", prov())
        assertEquals(1, r.observations.size)
        assertEquals(0, r.rejected.size)
    }

    @Test
    fun `plan capped at six steps`() {
        val stub = StubClient(
            (0 until 10).joinToString(",") { """{"tool":"status","args":{},"rationale":"$it"}""" }
                .let { "[$it]" })
        val agent = ChatAgent(stub, tools())
        val r = agent.run("x", "ctx", prov())
        assertTrue(r.observations.size <= 6)
    }

    @Test
    fun `tool vocabulary is fixed`() {
        val t = tools()
        assertEquals(setOf("status", "list_models", "list_works", "list_sessions",
            "read_work_file", "list_folder", "read_folder_file"), t.names().toSet())
    }
}
