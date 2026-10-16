package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ChatRunnerTest {

    private fun tmp(): File = Files.createTempDirectory("lola").toFile().apply { deleteOnExit() }

    private fun prov(id: String, name: String, enabled: Boolean, format: String = "openai") =
        Provider(id, name, "http://x", "k", "m", enabled, format)

    private class CapturingClient(private val answer: String = "model reply") : ChatClient() {
        var lastProvider: Provider? = null
        var lastMessages: List<ChatMessage>? = null
        override fun complete(p: Provider, messages: List<ChatMessage>): String {
            lastProvider = p; lastMessages = messages
            return answer
        }
    }

    private fun tools() = AgentTools(
        models = { "E1 observed: none" },
        works = { "E1 observed: none" },
        sessions = { "E1 observed: s1" },
        status = { "E1 observed: L0..L4" },
        readFile = { "E2 cited-local: x" },
        listFolder = { "E1 observed: empty" },
        readFolderFile = { _, _ -> "E2 cited-local: f" }
    )

    private fun makeRunner(dir: File, store: ProviderStore, sessions: ChatSessions, client: ChatClient): ChatRunner =
        ChatRunner(
            store = store,
            sessions = sessions,
            client = client,
            agentFactory = { ChatAgent(client, tools()) },
            template = { "tpl" },
            workContext = { "no active work" },
            statusLine = { "" }
        )

    @Test
    fun `no provider gives honest L0 fallback and stores both messages`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client)

        runner.run("hello", false)
        assertFalse(runner.busy)
        val sid = runner.activeSession
        assertNotNull(sid)
        val log = sessions.load(sid!!)
        assertEquals(2, log.size)
        assertEquals("user", log[0].role)
        assertEquals("hello", log[0].content)
        assertEquals("assistant", log[1].role)
        assertTrue(log[1].content.contains("L0"))
        assertTrue(log[1].content.contains("no provider enabled", true))
        assertNull(client.lastMessages) // no network call made
    }

    @Test
    fun `active provider is used for plain chat`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("p1", "one", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient("real reply")
        val runner = makeRunner(dir, store, sessions, client)

        runner.run("hi", false)
        val sid = runner.activeSession!!
        val log = sessions.load(sid)
        assertEquals("real reply", log.last().content)
        assertEquals("p1", client.lastProvider?.id)
        val msgs = client.lastMessages!!
        assertEquals("tpl", msgs.first().content)
        assertEquals("hi", msgs.last().content)
    }

    @Test
    fun `session bound provider wins over global active`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("global", "g", enabled = true))
        store.save(prov("bound", "b", enabled = false))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client)
        val sid = runner.ensureSession()
        sessions.bindProvider(sid, "bound")
        runner.activeSession = sid

        runner.run("hi", false)
        assertEquals("bound", client.lastProvider?.id)
    }

    @Test
    fun `an overlay request stays in its originating chat when selection changes`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("global", "g", enabled = true))
        store.save(prov("coding", "c", enabled = false))
        val sessions = ChatSessions(File(dir, "chat"))
        val coding = sessions.create("coding", null)
        val maintenance = sessions.create("maintenance", null)
        sessions.bindProvider(coding, "coding")
        sessions.select(coding)
        val client = CapturingClient("done")
        val runner = makeRunner(dir, store, sessions, client)
        runner.activeSession = maintenance // UI changed after user tapped Send
        sessions.select(maintenance)
        runner.run("compile this", false, coding)
        assertEquals("coding", client.lastProvider?.id)
        assertEquals("compile this", sessions.load(coding).first().content)
        assertEquals("done", sessions.load(coding).last().content)
        assertTrue(sessions.load(maintenance).isEmpty())
        assertEquals(maintenance, sessions.selectedId())
        assertEquals("global", runner.resolveProvider(maintenance)?.id)
    }

    @Test
    fun `rapid async sends accept only one request and preserve the correct transcript`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("ready", "ready", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val sid = sessions.create("Parallel", null)
        sessions.select(sid)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = AtomicInteger(0)
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "first response timed out" }
                completed.incrementAndGet()
                return "reply"
            }
        }
        val runner = makeRunner(dir, store, sessions, client)
        try {
            assertTrue(runner.runAsync("first", false, sid))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(runner.busy)
            assertFalse(runner.runAsync("second", false, sid))
            assertFalse(runner.run("third", false, sid))
        } finally {
            release.countDown()
        }
        val deadline = System.currentTimeMillis() + 5000
        while (runner.busy && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse("async runner never released busy guard", runner.busy)
        assertEquals(1, completed.get())
        assertEquals(listOf("first", "reply"), sessions.load(sid).map { it.content })
        assertTrue(runner.run("fourth", false, sid))
        assertEquals(2, completed.get())
    }

    @Test
    fun `main and overlay runners share one generation gate`() {
        val root = tmp()
        val store = ProviderStore(File(root, "providers"))
        store.save(prov("active", "active", enabled = true))
        val sessions = ChatSessions(File(root, "chat"))
        val mainChat = sessions.create("main", null)
        val bubbleChat = sessions.create("bubble", null)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return "first answer"
            }
        }
        val first = makeRunner(root, store, sessions, slow)
        val second = makeRunner(root, store, ChatSessions(File(root, "chat")), CapturingClient())
        try {
            assertTrue(first.runAsync("first", false, mainChat))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertFalse("second runner must not interleave turns", second.runAsync("second", false, bubbleChat))
            assertTrue(sessions.load(bubbleChat).isEmpty())
        } finally {
            release.countDown()
        }
        val deadline = System.currentTimeMillis() + 5000
        while (first.busy && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse(first.busy)
        assertTrue(second.run("second", false, bubbleChat))
        assertEquals(listOf("first", "first answer"), sessions.load(mainChat).map { it.content })
        assertEquals(2, sessions.load(bubbleChat).size)
    }

    @Test
    fun `deleted or invalid pinned session cannot redirect the reply`() {
        val root = tmp()
        val sessions = ChatSessions(File(root, "chat"))
        val fresh = sessions.create("Fresh", null)
        val removed = sessions.create("Removed", null)
        sessions.select(fresh)
        assertTrue(sessions.delete(removed))
        val runner = makeRunner(root, ProviderStore(File(root, "prov")), sessions, CapturingClient())
        assertFalse(runner.run("lost?", false, removed))
        assertFalse(runner.run("unsafe?", false, "../traversal"))
        assertFalse(runner.busy)
        assertTrue(sessions.load(fresh).isEmpty())
        assertEquals(1, sessions.list().size)
    }

    @Test
    fun `agent without provider runs L0 plan and labels source`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client)

        runner.run("list my models", true)
        val sid = runner.activeSession!!
        val log = sessions.load(sid)
        // user, agent-start, tool(plan: list_models), tool(plan: status), obs list_models, obs status, answer
        assertTrue(log.any { it.role == "agent" && it.content.contains("L0 local") })
        assertTrue(log.any { it.role == "tool" && it.content.contains("list_models") })
        val answer = log.last()
        assertEquals("assistant", answer.role)
        assertTrue(answer.content.contains("(L0:local)"))
    }

    @Test
    fun `busy guard is released after completion`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        val sessions = ChatSessions(File(dir, "chat"))
        val runner = makeRunner(dir, store, sessions, CapturingClient())
        runner.run("a", false)
        assertFalse(runner.busy)
        // a second run must not be dropped
        runner.run("b", false)
        val log = sessions.load(runner.activeSession!!)
        assertEquals(4, log.size)
    }

    @Test
    fun `github format selects chat completions endpoint and copilot auth`() {
        // endpoint selection is the pure JVM part of the GitHub provider path;
        // headers are applied in complete() when format == "github".
        val client = object : ChatClient() {
            var path: String? = null
            override fun endpointPath(p: Provider): String { path = super.endpointPath(p); return path!! }
        }
        val gh = Provider("gh", "gh", "http://h", "tok", "gpt-4o", true, "github")
        assertEquals("/chat/completions", client.endpointPath(gh))
        val oa = Provider("oa", "oa", "http://h", "k", "m", true)
        assertEquals("/v1/chat/completions", client.endpointPath(oa))
        val hf = Provider("hf", "hf", "https://api-inference.huggingface.co", "tok", "m", true, "huggingface")
        assertEquals("/v1/chat/completions", client.endpointPath(hf))
    }

    @Test
    fun `provider format persists and defaults to openai for legacy files`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("g1", "gh", enabled = true, format = "github"))
        store.save(prov("o1", "oa", enabled = false))
        store.save(prov("h1", "hf", enabled = false, format = "huggingface"))
        assertEquals("github", store.get("g1")?.format)
        assertEquals("openai", store.get("o1")?.format)
        assertEquals("huggingface", store.get("h1")?.format)
        // legacy json without format key
        File(File(dir, "prov"), "legacy.json").writeText(
            """{"id":"legacy","name":"l","base_url":"http://l","api_key":"","model":"m","enabled":false}"""
        )
        assertEquals("openai", store.get("legacy")?.format)
        val red = store.get("g1")!!.redacted()
        assertEquals("github", red["format"])
    }
}
