package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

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

    private fun makeRunner(dir: File, store: ProviderStore, sessions: ChatSessions, client: CapturingClient): ChatRunner =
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
        assertEquals("user_local", log[0].role)
        assertEquals("hello", log[0].content)
        assertEquals("assistant_local", log[1].role)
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
    fun `enabled session bound provider wins over global active`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("global", "g", enabled = true))
        store.save(prov("bound", "b", enabled = true))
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
    fun `disabled session binding cannot bypass API disconnect or fall back to another endpoint`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("global", "g", enabled = true))
        store.save(prov("bound", "b", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client)
        val sid = runner.ensureSession()
        sessions.bindProvider(sid, "bound")
        store.save(prov("bound", "b", enabled = false))

        runner.run("avoid charges", false)
        assertNull(client.lastProvider)
        assertNull(client.lastMessages)
        assertTrue(sessions.load(sid).last().content.contains("L0"))
    }

    @Test
    fun `removed session provider does not silently route to an enabled provider`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("global", "g", enabled = true))
        store.save(prov("bound", "b", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client)
        val sid = runner.ensureSession()
        sessions.bindProvider(sid, "bound")
        store.remove("bound")

        runner.run("avoid unintended endpoint", false)
        assertNull(client.lastProvider)
        assertNull(client.lastMessages)
        assertTrue(sessions.load(sid).last().content.contains("L0"))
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
        assertEquals("assistant_local", answer.role)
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
    fun `concurrent run attempts cannot enter client twice`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("p1", "one", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                calls.incrementAndGet()
                entered.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                return "ok"
            }
        }
        val runner = ChatRunner(store, sessions, client, { ChatAgent(client, tools()) },
            { "tpl" }, { "" }, { "" })
        val first = Thread { runner.run("first", false) }
        first.start()
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("session changes must be blocked while runner active", ChatRunner.isAnyRequestRunning())
            val second = Thread { runner.run("second", false) }
            second.start()
            second.join(2000)
            assertFalse("second request must return while first is busy", second.isAlive)
            assertEquals(1, calls.get())
        } finally {
            release.countDown()
            first.join(5000)
        }
        assertFalse(runner.busy)
        assertFalse("request activity must clear after completion", ChatRunner.isAnyRequestRunning())
        assertEquals(2, sessions.load(runner.activeSession!!).size)
    }





    @Test
    fun `new chat created under runner keeps dispatched work association`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        val sessions = ChatSessions(File(dir, "sessions"))
        val client = CapturingClient()
        val runner = ChatRunner(store, sessions, client,
            { ChatAgent(client, tools()) }, { "policy" }, { "" }, { "" },
            newSessionWorkId = { "work-latest" })
        runner.run("hello", false, selectedSession = null, newWorkId = "work-at-dispatch")
        val sid = runner.activeSession!!
        assertEquals("work-at-dispatch", sessions.get(sid)?.workId)
        assertEquals("hello", sessions.load(sid).first().content)
    }

    @Test
    fun `explicitly dispatched session wins over later runner selection`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        val sessions = ChatSessions(File(dir, "sessions"))
        val first = sessions.create("first", null)
        val later = sessions.create("later", null)
        val runner = makeRunner(dir, store, sessions, CapturingClient()).apply {
            activeSession = later
        }
        runner.run("dispatched", false, selectedSession = first, newWorkId = null)
        assertEquals("later", runner.activeSession)
        assertEquals("dispatched", sessions.load(first).first().content)
        assertTrue(sessions.load(later).isEmpty())
    }

    @Test
    fun `cross surface session mutation is rejected during admitted requests`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        store.save(prov("p1", "one", enabled = true))
        val sessions = ChatSessions(File(dir, "sessions"))
        val sid = sessions.create("Original", null)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                entered.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                return "ok"
            }
        }
        val runner = ChatRunner(store, sessions, client,
            { ChatAgent(client, tools()) }, { "tpl" }, { "" }, { "" })
        runner.activeSession = sid
        val worker = Thread { runner.run("message", false) }
        worker.start()
        try {
            assertTrue("request must reach provider", entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            var mutated = false
            val allowed = ChatRunner.mutateIfIdle(false) {
                mutated = true
                sessions.rename(sid, "Raced")
                true
            }
            assertFalse(allowed)
            assertFalse(mutated)
            assertEquals("Original", sessions.get(sid)?.title)
        } finally {
            release.countDown()
            worker.join(5000)
        }
        assertFalse(worker.isAlive)
        assertTrue(ChatRunner.mutateIfIdle(false) {
            sessions.rename(sid, "Updated")
            true
        })
        assertEquals("Updated", sessions.get(sid)?.title)
    }

    @Test
    fun `mutation completes before a concurrently admitted request begins`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        val sessions = ChatSessions(File(dir, "sessions"))
        val sid = sessions.create("Original", null)
        val mutationEntered = java.util.concurrent.CountDownLatch(1)
        val releaseMutation = java.util.concurrent.CountDownLatch(1)
        val mutation = Thread {
            ChatRunner.mutateIfIdle(Unit) {
                mutationEntered.countDown()
                check(releaseMutation.await(5, java.util.concurrent.TimeUnit.SECONDS))
                sessions.rename(sid, "Updated")
            }
        }
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client).apply { activeSession = sid }
        val worker = Thread { runner.run("message", false) }
        mutation.start()
        try {
            assertTrue(mutationEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            worker.start()
            val deadline = System.nanoTime() +
                java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
            while (worker.state != Thread.State.BLOCKED &&
                System.nanoTime() < deadline) Thread.yield()
            assertEquals("request must wait for the atomic mutation",
                Thread.State.BLOCKED, worker.state)
            assertFalse(runner.busy)
            assertEquals("Original", sessions.get(sid)?.title)
        } finally {
            releaseMutation.countDown()
            mutation.join(5000)
            if (worker.state != Thread.State.NEW) worker.join(5000)
        }
        assertFalse(mutation.isAlive)
        assertFalse(worker.isAlive)
        assertEquals("Updated", sessions.get(sid)?.title)
        assertEquals(2, sessions.load(sid).size)
        assertFalse(ChatRunner.isAnyRequestRunning())
    }

    @Test
    fun `two surface runners serialize a shared conversation`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("p1", "one", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val sid = sessions.create("Shared", null)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val running = java.util.concurrent.atomic.AtomicInteger(0)
        val maxRunning = java.util.concurrent.atomic.AtomicInteger(0)
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                val n = running.incrementAndGet()
                maxRunning.updateAndGet { old -> maxOf(old, n) }
                val call = calls.incrementAndGet()
                try {
                    if (call == 1) {
                        entered.countDown()
                        check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    }
                    return "reply-$call"
                } finally {
                    running.decrementAndGet()
                }
            }
        }
        fun runner() = ChatRunner(store, sessions, client,
            { ChatAgent(client, tools()) }, { "tpl" }, { "" }, { "" }).apply {
            activeSession = sid
        }
        val web = runner()
        val overlay = runner()
        val first = Thread { web.run("web", false) }
        val second = Thread { overlay.run("overlay", false) }
        first.start()
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            second.start()
            Thread.sleep(100)
            assertTrue("queued runner must count as an active request",
                ChatRunner.isAnyRequestRunning())
            assertTrue("second runner must remain admitted while waiting", overlay.busy)
            assertEquals("overlay must not call provider during web request", 1, calls.get())
        } finally {
            release.countDown()
            first.join(5000)
            if (second.state != Thread.State.NEW) second.join(5000)
        }
        assertFalse(first.isAlive)
        assertFalse(second.isAlive)
        assertEquals(2, calls.get())
        assertEquals(1, maxRunning.get())
        val log = sessions.load(sid)
        assertEquals(4, log.size)
        assertEquals(listOf("user_cloud", "assistant_cloud", "user_cloud", "assistant_cloud"), log.map { it.role })
    }


    @Test
    fun `queued runner keeps admitted session when UI selection changes`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        store.save(prov("p1", "enabled", true))
        val sessions = ChatSessions(File(dir, "sessions"))
        val original = sessions.create("original", null)
        val other = sessions.create("other", null)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                if (messages.last().content == "first") {
                    entered.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
                return "answer"
            }
        }
        fun newRunner() = ChatRunner(store, sessions, client,
            { ChatAgent(client, tools()) }, { "policy" }, { "" }, { "" }).apply {
            activeSession = original
        }
        val firstRunner = newRunner()
        val queuedRunner = newRunner()
        val first = Thread { firstRunner.run("first", false) }
        val queued = Thread { queuedRunner.run("second", false) }
        first.start()
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            queued.start()
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
            while (!queuedRunner.busy && System.nanoTime() < deadline) Thread.yield()
            assertTrue(queuedRunner.busy)
            queuedRunner.activeSession = other
        } finally {
            release.countDown()
            first.join(5000)
            if (queued.state != Thread.State.NEW) queued.join(5000)
        }
        assertFalse(first.isAlive)
        assertFalse(queued.isAlive)
        assertEquals(listOf("first", "answer", "second", "answer"),
            sessions.load(original).map { it.content })
        assertTrue(sessions.load(other).isEmpty())
        assertEquals(other, queuedRunner.activeSession)
    }

    @Test
    fun `interrupted queued runner releases admission and preserves session`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        store.save(prov("p1", "one", enabled = true))
        val sessions = ChatSessions(File(dir, "sessions"))
        val sid = sessions.create("Shared", null)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                if (messages.last().content == "first") {
                    entered.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
                return "ok"
            }
        }
        fun newRunner() = ChatRunner(store, sessions, client,
            { ChatAgent(client, tools()) }, { "tpl" }, { "" }, { "" }).apply {
            activeSession = sid
        }
        val first = newRunner()
        val waiting = newRunner()
        val threadA = Thread { first.run("first", false) }
        val threadB = Thread { waiting.run("cancelled", false) }
        threadA.start()
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            threadB.start()
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
            while (!waiting.busy && System.nanoTime() < deadline) Thread.yield()
            assertTrue("waiting runner should be admitted", waiting.busy)
            threadB.interrupt()
            threadB.join(5000)
            assertFalse("interrupted waiter must finish", threadB.isAlive)
            assertFalse(waiting.busy)
            assertTrue("first request still running", ChatRunner.isAnyRequestRunning())
            assertTrue(waiting.lastError.orEmpty().contains("cancelled"))
        } finally {
            release.countDown()
            threadA.join(5000)
            if (threadB.isAlive) {
                threadB.interrupt()
                threadB.join(5000)
            }
        }
        assertFalse(threadA.isAlive)
        assertFalse(ChatRunner.isAnyRequestRunning())
        assertEquals(listOf("first", "ok"), sessions.load(sid).map { it.content })
    }

    @Test
    fun `reply observer failure cannot erase persisted answer`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        val sessions = ChatSessions(File(dir, "sessions"))
        val runner = ChatRunner(store, sessions, CapturingClient(),
            { ChatAgent(CapturingClient(), tools()) }, { "" }, { "" }, { "" },
            onReply = { throw IllegalStateException("observer failure") })
        runner.run("hello", false)
        val log = sessions.load(runner.activeSession!!)
        assertEquals(2, log.size)
        assertEquals("user_local", log.first().role)
        assertEquals("assistant_local", log.last().role)
        assertEquals("reply observer failed", runner.lastError)
        assertFalse(runner.busy)
        assertFalse(ChatRunner.isAnyRequestRunning())
    }

    @Test
    fun `provider exception text is never stored or shown to UI`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("p1", "one", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val secret = "sensitive-token-from-upstream"
        var callback = ""
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                throw IllegalStateException("upstream echoed $secret")
            }
        }
        val runner = ChatRunner(store, sessions, client, { ChatAgent(client, tools()) },
            { "tpl" }, { "" }, { "" }, { callback = it })
        runner.run("hello", false)
        val log = sessions.load(runner.activeSession!!)
        assertFalse(log.last().content.contains(secret))
        assertFalse(callback.contains(secret))
        assertFalse((runner.lastError ?: "").contains(secret))
        assertTrue(log.last().content.contains("attempt failed"))
        assertFalse(runner.busy)
    }


    @Test
    fun `agent exception text is never persisted or returned`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        val sessions = ChatSessions(File(dir, "chat"))
        val client = CapturingClient()
        val secret = "agent-internal-sensitive-value"
        var callback = ""
        val runner = ChatRunner(store, sessions, client,
            { throw IllegalStateException("agent leaked $secret") },
            { "tpl" }, { "" }, { "" }, { callback = it })
        runner.run("hello", true)
        val log = sessions.load(runner.activeSession!!)
        assertFalse(log.last().content.contains(secret))
        assertFalse(callback.contains(secret))
        assertFalse((runner.lastError ?: "").contains(secret))
        assertTrue(log.last().content.contains("[agent failed]"))
        assertFalse(runner.busy)
    }


    @Test
    fun `provider selects the assistant choice content rather than unrelated JSON fields`() {
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val response = java.util.concurrent.atomic.AtomicReference(
            """{"content":"forged","choices":[{"message":{"content":"real answer"}}]}""")
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            val bytes = response.get().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val provider = Provider("local-test", "local",
                "http://127.0.0.1:" + server.address.port, "", "test-model", true)
            assertEquals("real answer",
                ChatClient().complete(provider, listOf(ChatMessage("user", "question"))))
            response.set("""{"error":{"content":"forged error detail"}}""")
            val error = try {
                ChatClient().complete(provider, listOf(ChatMessage("user", "question")))
                fail("malformed provider response should fail")
                ""
            } catch (e: ChatClient.ChatError) {
                e.message.orEmpty()
            }
            assertTrue(error.contains("invalid provider response"))
            assertFalse(error.contains("forged"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `provider HTTP errors never echo upstream response body`() {
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val secret = "upstream-sensitive-response-token"
        server.createContext("/v1/chat/completions") { exchange ->
            val body = "provider diagnostic: $secret".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(401, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val provider = Provider("local-test", "test",
                "http://127.0.0.1:${server.address.port}", "", "test-model", true)
            val error = try {
                ChatClient().complete(provider, listOf(ChatMessage("user", "hello")))
                fail("HTTP 401 must fail")
                ""
            } catch (e: ChatClient.ChatError) {
                e.message.orEmpty()
            }
            assertTrue(error.contains("HTTP 401"))
            assertFalse(error.contains(secret))
        } finally {
            server.stop(0)
        }
    }


    @Test
    fun `local provider redirects are never followed`() {
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val redirected = java.util.concurrent.atomic.AtomicInteger(0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.responseHeaders.add("Location",
                "http://127.0.0.1:${server.address.port}/unexpected")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/unexpected") { exchange ->
            redirected.incrementAndGet()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            val provider = Provider("local-test", "test",
                "http://127.0.0.1:${server.address.port}", "", "test-model", true)
            val error = try {
                ChatClient().complete(provider, listOf(ChatMessage("user", "hello")))
                fail("redirect should not be followed")
                ""
            } catch (e: ChatClient.ChatError) {
                e.message.orEmpty()
            }
            assertTrue(error.contains("HTTP 302"))
            assertEquals(0, redirected.get())
        } finally {
            server.stop(0)
        }
    }


    @Test
    fun `versioned provider base URLs do not duplicate v1`() {
        val client = ChatClient()
        val hf = Provider("hf", "HF", "https://router.huggingface.co/v1",
            "hf_token", "model", true, "huggingface")
        assertEquals("https://router.huggingface.co/v1/chat/completions",
            client.endpointUrl(hf).toString())
        val groq = Provider("groq", "Groq", "https://api.groq.com/openai/v1",
            "token", "model", true)
        assertEquals("https://api.groq.com/openai/v1/chat/completions",
            client.endpointUrl(groq).toString())
        val root = Provider("root", "root", "https://api.openai.com",
            "token", "model", true)
        assertEquals("https://api.openai.com/v1/chat/completions",
            client.endpointUrl(root).toString())
    }

    @Test
    fun `remote plain HTTP and local HTTP bearer credentials are rejected`() {
        val client = ChatClient()
        val remote = Provider("remote", "remote", "http://example.com",
            "", "m", true)
        val local = Provider("local", "local", "http://127.0.0.1:11434",
            "should-never-be-sent", "m", true)
        for (p in listOf(remote, local)) {
            try {
                client.complete(p, listOf(ChatMessage("user", "hello")))
                fail("insecure provider should fail before network access")
            } catch (e: ChatClient.ChatError) {
                assertTrue(e.message.orEmpty().contains("rejected") ||
                    e.message.orEmpty().contains("HTTPS"))
                assertFalse(e.message.orEmpty().contains("should-never-be-sent"))
            }
        }
        val allowed = Provider("lan", "lan", "http://192.168.1.8:8080/v1",
            "", "local", true)
        assertEquals("http://192.168.1.8:8080/v1/chat/completions",
            client.endpointUrl(allowed).toString())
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

    @Test
    fun `unconsented local file observations never enter subsequent cloud chat history`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "prov"))
        store.save(prov("cloud", "cloud", enabled = true))
        val sessions = ChatSessions(File(dir, "chat"))
        val sentinel = "PRIVATE_WORK_DOCUMENT_SENTINEL_8471"
        val captured = mutableListOf<List<ChatMessage>>()
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                val wire = wireMessages(messages)
                captured.add(wire)
                if (wire.firstOrNull()?.content?.contains("planning head of LOLA") == true) {
                    return """[{"tool":"read_work_file","args":{"file_id":"doc1"},"rationale":"inspect content"}]"""
                }
                return "remote response"
            }
        }
        val tools = AgentTools(
            models = { "models" }, works = { "works" }, sessions = { "sessions" },
            status = { "status" }, readFile = { sentinel }, listFolder = { "folder" },
            readFolderFile = { _, _ -> sentinel }
        )
        val runner = ChatRunner(store, sessions, client,
            agentFactory = { ChatAgent(client, tools) }, template = { "trusted system" },
            workContext = { "document names only" }, statusLine = { "" })

        runner.run("read doc1", useAgent = true, allowFileContentEgress = false)
        val sid = runner.activeSession!!
        val stored = sessions.load(sid)
        assertEquals("assistant_local", stored.last().role)
        assertTrue(stored.last().content.contains(sentinel))
        assertEquals(1, captured.size)
        assertFalse(captured[0].any { it.content.contains(sentinel) })

        // Also guard messages written by older versions before explicit role tagging.
        sessions.append(sid, ChatMessage("assistant",
            "(L7:cloud) [Local-only observations — document contents NOT sent to the AI provider.] $sentinel"))
        runner.run("follow-up question", useAgent = false)
        assertEquals(2, captured.size)
        val sent = captured.last()
        assertTrue(sent.any { it.role == "user" && it.content == "follow-up question" })
        assertFalse("local document content reached a cloud request", sent.any {
            it.content.contains(sentinel) || it.role == "assistant_local"
        })
        assertTrue("the user should retain a local record",
            sessions.load(sid).any { it.role == "assistant_local" && it.content.contains(sentinel) })
    }

    @Test
    fun `offline user prompt is not sent after a provider is subsequently enabled`() {
        val dir = tmp()
        val providers = ProviderStore(File(dir, "providers"))
        val sessions = ChatSessions(File(dir, "sessions"))
        val client = CapturingClient("real model response")
        val runner = makeRunner(dir, providers, sessions, client)
        val privateOfflinePrompt = "PRIVATE_OFFLINE_PROMPT_7843"

        runner.run(privateOfflinePrompt, false)
        val sid = runner.activeSession!!
        assertEquals("user_local", sessions.load(sid).first().role)
        assertNull("no provider may be contacted during offline chat", client.lastMessages)

        providers.save(prov("cloud", "cloud", enabled = true))
        runner.run("cloud prompt", false)

        val sent = ChatClient().wireMessages(client.lastMessages!!)
        assertTrue("new prompt was sent", sent.any {
            it.role == "user" && it.content == "cloud prompt"
        })
        assertFalse("prior offline prompt leaked after provider activation", sent.any {
            it.content.contains(privateOfflinePrompt) || it.role == "user_local"
        })
        assertTrue("prior offline prompt is retained locally", sessions.load(sid).any {
            it.role == "user_local" && it.content == privateOfflinePrompt
        })
    }

    @Test
    fun `legacy transcript is denied by default allowed once then denied again`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        store.save(prov("cloud", "cloud", true))
        val sessions = ChatSessions(File(dir, "sessions"))
        val sid = sessions.create("legacy", null)
        val privateLegacy = "PRIVATE_OFFLINE_LEGACY_9382"
        val knownPrivateAgent = "PRIVATE_LOCAL_FILE_5529"
        sessions.append(sid, ChatMessage("user", privateLegacy))
        sessions.append(sid, ChatMessage("assistant", "harmless legacy reply"))
        sessions.append(sid, ChatMessage("assistant",
            "(L7:cloud) [Local-only observations — document contents NOT sent to the AI provider.] $knownPrivateAgent"))
        val client = CapturingClient("remote answer")
        val runner = makeRunner(dir, store, sessions, client)
        runner.activeSession = sid

        runner.run("fresh prompt", false)
        val firstWire = ChatClient().wireMessages(client.lastMessages!!)
        assertFalse(firstWire.any { it.content.contains(privateLegacy) })
        assertFalse(firstWire.any { it.content.contains(knownPrivateAgent) })
        assertEquals("user_cloud", sessions.load(sid).takeLast(2).first().role)
        assertEquals("assistant_cloud", sessions.load(sid).last().role)

        runner.run("consent only this turn", false, allowLegacyHistoryEgress = true)
        val consentedWire = ChatClient().wireMessages(client.lastMessages!!)
        assertTrue(consentedWire.any { it.role == "user" && it.content == privateLegacy })
        assertTrue(consentedWire.any { it.role == "assistant" && it.content == "harmless legacy reply" })
        assertFalse("known local-only data must stay local even with legacy permission",
            consentedWire.any { it.content.contains(knownPrivateAgent) })

        runner.run("ordinary request after consent expires", false)
        val thirdWire = ChatClient().wireMessages(client.lastMessages!!)
        assertFalse("legacy consent must not persist across turns",
            thirdWire.any { it.content.contains(privateLegacy) })
        assertTrue(thirdWire.any { it.role == "user" && it.content == "consent only this turn" })
        assertTrue(thirdWire.any { it.role == "assistant" && it.content == "remote answer" })
        assertTrue(thirdWire.any { it.role == "user" && it.content == "ordinary request after consent expires" })
    }

    @Test
    fun `legacy history consent never overrides bound disabled provider`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        store.save(prov("enabled", "enabled", true))
        store.save(prov("disabled", "disabled", false))
        val sessions = ChatSessions(File(dir, "sessions"))
        val sid = sessions.create("legacy bound", null)
        sessions.append(sid, ChatMessage("user", "LEGACY_CONFIDENTIAL_9012"))
        sessions.bindProvider(sid, "disabled")
        val client = CapturingClient()
        val runner = makeRunner(dir, store, sessions, client)
        runner.activeSession = sid
        runner.run("try sharing", false, allowLegacyHistoryEgress = true)
        assertNull("disabled bound provider must not be bypassed", client.lastMessages)
        assertEquals("user_local", sessions.load(sid).takeLast(2).first().role)
    }

    @Test
    fun `provider change after native approval fails closed before network dispatch`() {
        val dir = tmp()
        val store = ProviderStore(File(dir, "providers"))
        store.save(prov("cloud", "original", true))
        val approved = store.get("cloud")!!.copy()
        val sessions = ChatSessions(File(dir, "sessions"))
        val client = CapturingClient("remote answer")
        val runner = makeRunner(dir, store, sessions, client)
        store.save(approved.copy(baseUrl = "https://changed-endpoint.example/v1"))
        val sensitive = "PRIVATE_NATIVE_CONSENT_1187"
        runner.run(sensitive, false, expectedProvider = approved)
        assertNull("changed endpoint must not receive the approved prompt", client.lastMessages)
        val sid = runner.activeSession!!
        assertEquals("user_local", sessions.load(sid).first().role)
        assertEquals("assistant_local", sessions.load(sid).last().role)

        // After a fresh approval for the restored configuration, traffic is permitted.
        store.save(approved)
        runner.run("newly approved prompt", false, expectedProvider = approved)
        assertEquals("cloud", client.lastProvider?.id)
        assertTrue(client.lastMessages!!.any { it.content == "newly approved prompt" })
        assertFalse(client.lastMessages!!.any { it.content.contains(sensitive) })
    }

    @Test
    fun `cloud agent never reads unconsented Work filenames into planning context`() {
        val dir = tmp()
        val providers = ProviderStore(File(dir, "providers"))
        providers.save(prov("cloud", "cloud", true))
        val sessions = ChatSessions(File(dir, "sessions"))
        val secret = "PRIVATE_CEET_WORK_FILENAME_741"
        val observed = mutableListOf<List<ChatMessage>>()
        var contextReads = 0
        val client = object : ChatClient() {
            override fun complete(p: Provider, messages: List<ChatMessage>): String {
                observed.add(wireMessages(messages))
                return if (messages.first().content.contains("planning head of LOLA")) {
                    """[{"tool":"status","args":{},"rationale":"check"}]"""
                } else "cloud summary"
            }
        }
        val runner = ChatRunner(
            providers, sessions, client,
            { ChatAgent(client, tools()) },
            { "trusted system" },
            { contextReads++; "Work filenames: $secret" }, { "" }
        )

        runner.run("status query", useAgent = true, allowFileContentEgress = false)
        assertTrue(observed.isNotEmpty())
        assertFalse("denied Work filenames leaked to provider", observed.flatten().any {
            it.content.contains(secret)
        })
        assertEquals("unapproved request must not read filenames", 0, contextReads)
        assertEquals("assistant_local", sessions.load(runner.activeSession!!).last().role)

        observed.clear()
        runner.run("approved status query", useAgent = true, allowFileContentEgress = true)
        assertTrue("approved request may include Work metadata in planner", observed.flatten().any {
            it.content.contains(secret)
        })
        assertEquals(1, contextReads)
        assertEquals("assistant_local", sessions.load(runner.activeSession!!).last().role)

        observed.clear()
        runner.run("plain follow-up", useAgent = false)
        assertFalse("prior agent observations must not replay on next cloud turn",
            observed.flatten().any { it.content.contains(secret) })
    }
}
