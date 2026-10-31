package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

class PluginLayerTest {

    private fun tempDir(name: String): File {
        val d = Files.createTempDirectory("lola_$name").toFile()
        d.deleteOnExit()
        return d
    }

    // -- ChatSessions ------------------------------------------------------

    @Test
    fun `sessions create list load append recall rename delete`() {
        val d = tempDir("chat")
        val s = ChatSessions(d)
        val id1 = s.create("First chat", "work-a")
        val id2 = s.create("First chat", null)  // same title -> unique id
        assertNotEquals(id1, id2)
        s.append(id1, ChatMessage("user", "hello"))
        s.append(id1, ChatMessage("assistant", "hi"))
        assertEquals(2, s.load(id1).size)
        assertEquals("First chat", s.get(id1)?.title)
        assertEquals("work-a", s.get(id1)?.workId)
        assertEquals(2, s.list().size)
        // newest first
        assertEquals(id2, s.list().first().id)
        s.rename(id2, "Renamed")
        assertEquals("Renamed", s.get(id2)?.title)
        // recall: messages survive a "restart"
        val s2 = ChatSessions(d)
        assertEquals(2, s2.load(id1).size)
        // clear vs delete
        assertTrue(s2.clear(id1))
        assertEquals(0, s2.load(id1).size)
        assertTrue(s2.delete(id2))
        assertEquals(0, s2.list().size)
    }

    @Test
    fun `append rejects missing or deleted session without creating orphan log`() {
        val dir = tempDir("missing_session")
        val sessions = ChatSessions(dir)
        val id = sessions.create("temporary", null)
        assertTrue(sessions.delete(id))
        try {
            sessions.append(id, ChatMessage("user", "should not resurrect"))
            fail("deleted session append must fail")
        } catch (_: ChatSessions.SessionsError) { }
        assertFalse(File(dir, id).exists())
        try {
            sessions.append("unknown", ChatMessage("user", "orphan"))
            fail("unknown session append must fail")
        } catch (_: ChatSessions.SessionsError) { }
        assertFalse(File(dir, "unknown").exists())
    }

    @Test
    fun `session ids are path-safe`() {
        val d = tempDir("chat2")
        val s = ChatSessions(d)
        val id = s.create("../../etc", null)
        assertTrue(!id.contains('/'))
        s.append(id, ChatMessage("user", "x"))
        assertEquals(1, s.load(id).size)
        try { s.get("../bad"); fail("traversal") } catch (e: ChatSessions.SessionsError) { }
        try { s.get("a/b"); fail("traversal") } catch (e: ChatSessions.SessionsError) { }
    }

    @Test
    fun `message content is single-lined on storage`() {
        val d = tempDir("chat3")
        val s = ChatSessions(d)
        val id = s.create("c", null)
        s.append(id, ChatMessage("user", "line1\nline2\ttab"))
        val loaded = s.load(id)
        assertEquals(1, loaded.size)
        assertTrue(loaded[0].content.contains("line1 line2 tab") || loaded[0].content.contains("line1"))
        assertFalse(loaded[0].content.contains("\n"))
    }

    // -- per-chat model binding (multi-chat capability) ----------------------

    @Test
    fun `session provider binding persists and unbinds`() {
        val d = tempDir("chatprov")
        val s = ChatSessions(d)
        val id = s.create("bound", null)
        assertNull(s.get(id)?.providerId)
        s.bindProvider(id, "prov-a")
        assertEquals("prov-a", s.get(id)?.providerId)
        // binding survives a restart
        assertEquals("prov-a", ChatSessions(d).get(id)?.providerId)
        // rename keeps the binding
        s.rename(id, "renamed")
        assertEquals("prov-a", s.get(id)?.providerId)
        // unbind -> null (follow active provider)
        s.bindProvider(id, null)
        assertNull(s.get(id)?.providerId)
        // binding to unknown session is rejected
        try { s.bindProvider("nope", "prov-a"); fail("should throw") } catch (e: ChatSessions.SessionsError) { }
    }

    @Test
    fun `export text renders a shareable transcript`() {
        val d = tempDir("chatshare")
        val s = ChatSessions(d)
        val id = s.create("Share me", "work-x")
        s.append(id, ChatMessage("user", "hello\nworld"))
        s.append(id, ChatMessage("assistant", "hi there"))
        s.append(id, ChatMessage("tool", "plan: status"))
        val txt = s.exportText(id)
        assertTrue(txt.startsWith("# Share me"))
        assertTrue(txt.contains("**You**"))
        assertTrue(txt.contains("**LOLA**"))
        assertTrue(txt.contains("> _tool_"))
        assertTrue(txt.contains("plan: status"))
        // content is single-lined in the transcript (one "hello" line)
        assertEquals(1, txt.lines().count { it.contains("hello") })
        assertTrue(txt.contains("hello world"))
        // unknown session rejected
        try { s.exportText("nope"); fail("should throw") } catch (e: ChatSessions.SessionsError) { }
    }

    // -- WorksStore folders ------------------------------------------------

    @Test
    fun `work folders persist reference not copy`() {
        val d = tempDir("works")
        val ws = WorksStore(d)
        val w = ws.createWork("my work")
        // nothing copied: only meta.txt in the work dir
        ws.addFolder(w, "docs", "content://docs/tree/123")
        ws.addFolder(w, "docs", "content://docs/tree/456")  // same name -> unique id
        val folders = ws.folders(w)
        assertEquals(2, folders.size)
        assertEquals(setOf("docs", "docs-2"), folders.map { it.folderId }.toSet())
        assertEquals("content://docs/tree/123", folders[0].uri)
        // work listing carries folders
        val wmap = ws.works().first { it["id"] == w }
        assertEquals(2, (wmap["folders"] as List<WorkFolder>).size)
        // no file copies happened
        assertTrue((ws.files(w)).isEmpty())
        // remove one
        assertTrue(ws.removeFolder(w, "docs-2"))
        assertEquals(1, ws.folders(w).size)
        assertFalse(ws.removeFolder(w, "docs-2"))
        // traversal-safe folder ids
        try { ws.removeFolder(w, "../x"); fail() } catch (e: WorksStore.WorksError) { }
    }

    @Test
    fun `saved folder names with braces and quotes survive reload`() {
        val root = tempDir("folders_json")
        val ws = WorksStore(root)
        val work = ws.createWork("Reference")
        val label = "Electrical } archive, \"Rev 2\" ☺"
        val uri = "content://docs/tree/abc%7Ddef"
        val added = ws.addFolder(work, label, uri)
        val found = WorksStore(root).folders(work).single()
        assertEquals(added.folderId, found.folderId)
        assertEquals(label, found.name)
        assertEquals(uri, found.uri)
        assertTrue(WorksStore(root).removeFolder(work, found.folderId))
        assertTrue(ws.folders(work).isEmpty())
    }

    @Test
    fun `Work folder metadata remains parseable while writes replace the file`() {
        val root = tempDir("folders_atomic")
        val ws = WorksStore(root)
        val work = ws.createWork("Atomic folders")
        ws.addFolder(work, "first", "content://tree/first")
        val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val reader = Thread {
            while (!finished.get()) {
                val observed = ws.folders(work)
                if (observed.isEmpty() || observed.any { it.uri.isBlank() }) {
                    errors.add("partially written folder manifest")
                    return@Thread
                }
            }
        }
        reader.start()
        try {
            for (index in 1..40) {
                ws.addFolder(work, "manual $index", "content://tree/$index")
            }
        } finally {
            finished.set(true)
            reader.join(5000)
        }
        assertFalse(reader.isAlive)
        assertTrue(errors.joinToString("; "), errors.isEmpty())
        assertEquals(41, ws.folders(work).size)
        assertFalse(File(root, work).listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test
    fun `session rename metadata replacements leave no temporary files`() {
        val root = tempDir("sessions_atomic")
        val ws = ChatSessions(root)
        val id = ws.create("Original", null)
        repeat(25) { ws.rename(id, "Updated $it") }
        assertEquals("Updated 24", ChatSessions(root).get(id)?.title)
        assertFalse(File(root, id).listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test
    fun `works list and rename and delete`() {
        val d = tempDir("works2")
        val ws = WorksStore(d)
        val a = ws.createWork("alpha")
        val b = ws.createWork("alpha")
        assertNotEquals(a, b)
        val f = File(d, "scratch.txt").apply { writeText("hello") }
        val wf = ws.addFile(a, f, "hello.txt")
        assertEquals(5L, wf.sizeBytes)
        val amap = ws.works().first { it["id"] == a }
        assertEquals(1, (amap["files"] as List<WorkFile>).size)
        assertTrue(ws.removeFile(a, wf.fileId))
        assertTrue(ws.files(a).isEmpty())
        assertTrue(ws.removeWork(b))
        assertEquals(1, ws.works().size)
    }

    @Test
    fun `imported Work filenames persist and duplicate names do not overwrite`() {
        val root = tempDir("works_named")
        val ws = WorksStore(root)
        val work = ws.createWork("Research")
        val src = File(root, "input.txt").apply { writeText("original bytes") }
        val first = ws.addFile(work, src, "Annual report.pdf")
        val second = ws.addFile(work, src, "Annual report.pdf")
        assertNotEquals(first.fileId, second.fileId)
        assertEquals("Annual report.pdf", first.filename)
        val reloaded = WorksStore(root).files(work)
        assertEquals(2, reloaded.size)
        assertTrue(reloaded.all { it.filename == "Annual report.pdf" })
        assertTrue(reloaded.all { File(it.path).readText() == "original bytes" })
        assertTrue(ws.removeFile(work, first.fileId))
        assertFalse(File(root, "$work/${first.fileId}.name").exists())
        assertEquals(1, ws.files(work).size)
    }

    @Test
    fun `streamed Work import persists bytes and original name`() {
        val root = tempDir("works_stream")
        val ws = WorksStore(root)
        val id = ws.createWork("Manuals")
        val payload = ByteArray(256 * 1024) { (it % 127).toByte() }
        val added = ws.addStreamFile(id, java.io.ByteArrayInputStream(payload), "A350 Manual.pdf")
        assertEquals(payload.size.toLong(), added.sizeBytes)
        assertArrayEquals(payload, File(added.path).readBytes())
        val fresh = WorksStore(root).files(id).single()
        assertEquals("A350 Manual.pdf", fresh.filename)
        assertEquals(added.fileId, fresh.fileId)
        assertTrue(File(root, "$id/${added.fileId}.name").isFile)
        assertEquals(0, File(root, id).listFiles()!!.count { it.name.endsWith(".part") })
    }

    @Test
    fun `failing SAF stream cleans staging and never shows partial files`() {
        val root = tempDir("works_stream_fail")
        val ws = WorksStore(root)
        val id = ws.createWork("Manuals")
        val broken = object : java.io.InputStream() {
            var calls = 0
            override fun read(): Int = throw java.io.IOException("test stream failed")
            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                if (calls++ > 0) throw java.io.IOException("test stream failed")
                bytes[off] = 65
                return 1
            }
        }
        try {
            ws.addStreamFile(id, broken, "incomplete.pdf")
            fail("read failure must propagate")
        } catch (_: java.io.IOException) { }
        assertTrue(ws.files(id).isEmpty())
        assertEquals(listOf("meta.txt"), File(root, id).listFiles()!!.map { it.name })
    }

    @Test
    fun `Work file removal cannot delete metadata or arbitrary files`() {
        val root = tempDir("works_guard")
        val ws = WorksStore(root)
        val work = ws.createWork("Safe")
        ws.addFolder(work, "Reference folder", "content://docs/tree/abc")
        val meta = File(root, "$work/meta.txt")
        val folders = File(root, "$work/folders.json")
        for (id in listOf("meta.txt", "folders.json", ".", "..", "../other", "f123.name")) {
            try {
                ws.removeFile(work, id)
                fail("invalid file ID should be rejected: $id")
            } catch (_: WorksStore.WorksError) { }
        }
        assertTrue(meta.isFile)
        assertTrue(folders.isFile)
        assertEquals(1, ws.folders(work).size)
    }

    // -- ProviderStore -----------------------------------------------------

    @Test
    fun `provider store redacts key and persists`() {
        val d = tempDir("prov")
        val ps = ProviderStore(d)
        ps.save(Provider("gpt", "OpenAI", "https://api.openai.com/", "sk-abcdefgh1234", "gpt-4o-mini", true))
        val got = ps.get("gpt")!!
        assertEquals("https://api.openai.com", got.baseUrl)
        assertEquals("sk-abcdefgh1234", got.apiKey)
        // redacted form never exposes the key
        val red = got.redacted()
        assertEquals("•••1234", red["api_key"])
        assertNotEquals("sk-abcdefgh1234", red["api_key"])
        // active = the enabled one
        assertEquals("gpt", ps.active?.id)
        // reload from disk
        val ps2 = ProviderStore(d)
        assertEquals("sk-abcdefgh1234", ps2.get("gpt")?.apiKey)
        // id validation
        try { ps.save(Provider("../x", "n", "u", "k", "m", false)); fail() } catch (e: ProviderStore.ProviderError) { }
        // delete
        assertTrue(ps2.remove("gpt"))
        assertNull(ps2.active)
    }

    @Test
    fun `provider staged updates preserve data and leave no temp files`() {
        val dir = tempDir("provider_stage")
        val store = ProviderStore(dir)
        val old = Provider("staged", "first", "https://api.openai.com",
            "token-secret", "m1", false)
        store.save(old)
        store.save(old.copy(name = "second", model = "m2"))
        val got = ProviderStore(dir).get("staged")!!
        assertEquals("second", got.name)
        assertEquals("m2", got.model)
        assertEquals("token-secret", got.apiKey)
        assertEquals(listOf("staged.json"), dir.listFiles()!!.map { it.name })
    }

    @Test
    fun `provider secret file is not readable or writable by other users`() {
        val dir = tempDir("provider_perms")
        val store = ProviderStore(dir)
        store.save(Provider("private", "OpenAI", "https://api.openai.com",
            "test-secret-not-real", "gpt-4o-mini", true))
        val path = File(dir, "private.json").toPath()
        val perms = try {
            Files.getPosixFilePermissions(path)
        } catch (_: UnsupportedOperationException) {
            return // Host filesystem has no POSIX mode bits (for example Windows).
        }
        assertTrue("owner should be able to read", PosixFilePermission.OWNER_READ in perms)
        assertTrue("owner should be able to write", PosixFilePermission.OWNER_WRITE in perms)
        for (bit in listOf(
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE,
        )) assertFalse("provider secret exposed via $bit", bit in perms)
    }

    @Test
    fun `provider and session JSON strings round-trip Unicode and control escapes`() {
        val root = tempDir("json_roundtrip")
        val secret = "key\r\n\t\b\u000C\u0000\\\"☺"
        val store = ProviderStore(File(root, "providers"))
        store.save(Provider("control", "name☺", "https://api.openai.com",
            secret, "model", false))
        assertEquals(secret, ProviderStore(File(root, "providers")).get("control")?.apiKey)
        val chats = ChatSessions(File(root, "chat"))
        val title = "Chat\r\n\t\b\u000C\u0000\\\"☺"
        val id = chats.create(title, null)
        assertEquals(title, ChatSessions(File(root, "chat")).get(id)?.title)
    }

    @Test
    fun `provider with special chars round-trips`() {
        val d = tempDir("prov2")
        val ps = ProviderStore(d)
        ps.save(Provider("p", "na\"me \\ x", "https://h/p?a=1&b=2", "key-with-'quotes\"", "m/odd", true))
        val got = ps.get("p")!!
        assertEquals("na\"me \\ x", got.name)
        assertEquals("key-with-'quotes\"", got.apiKey)
        assertEquals("m/odd", got.model)
    }

    @Test
    fun `wire messages exclude internal agent audit roles without dropping chat context`() {
        val messages = listOf(
            ChatMessage("system", "policy"),
            ChatMessage("user", "question"),
            ChatMessage("agent", "internal plan"),
            ChatMessage("tool", "internal observation"),
            ChatMessage("assistant", "answer"),
            ChatMessage("user", "follow-up"),
        )
        val result = ChatClient().wireMessages(messages)
        assertEquals(listOf("system", "user", "assistant", "user"), result.map { it.role })
        assertFalse(result.any { it.content.contains("internal") })
    }

    @Test
    fun `wire messages cap applies after filtering invalid roles`() {
        val messages = (1..40).map { ChatMessage("user", "msg$it") } +
            listOf(ChatMessage("tool", "secret audit"), ChatMessage("agent", "plan"))
        val result = ChatClient().wireMessages(messages)
        assertEquals(32, result.size)
        assertEquals("msg9", result.first().content)
        assertEquals("msg40", result.last().content)
    }

    @Test
    fun `system policy survives a long conversation and later system roles are excluded`() {
        val messages = listOf(ChatMessage("system", "policy")) +
            (1..45).map { ChatMessage("user", "msg$it") } +
            listOf(ChatMessage("tool", "internal audit"), ChatMessage("system", "untrusted"))
        val wire = ChatClient().wireMessages(messages)
        assertEquals(32, wire.size)
        assertEquals("system", wire.first().role)
        assertEquals("policy", wire.first().content)
        assertEquals("msg15", wire[1].content)
        assertEquals("msg45", wire.last().content)
        assertFalse(wire.any { it.content == "untrusted" || it.role == "tool" })
    }

    @Test
    fun `JSON escaping handles all ASCII control characters`() {
        assertEquals("\\b\\f\\u0000", J.esc("\b\u000C\u0000"))
        for (code in 0..31) {
            val escaped = J.esc(code.toChar().toString())
            assertFalse("unescaped control $code", escaped.any { it.code < 32 })
        }
    }

    // -- ChatClient JSON framing (no network: malformed/edge content) -------

    @Test
    fun `escapes are applied consistently via J`() {
        assertEquals("a\\\\b", J.esc("a\\b"))   // a\b   -> a\\b
        assertEquals("a\\nb", J.esc("a\nb"))    // a<NL>b -> a\nb
        assertEquals("q\\\"q", J.esc("q\"q"))   // q"q   -> q\"q
        assertEquals("x\\ty", J.esc("x\ty"))    // x<TAB>y -> x\ty
    }

    @Test
    fun `cloud history filters local-only replies and legacy unconsented file output`() {
        val sentinel = "PRIVATE_LOCAL_CONTENT_5327"
        val raw = listOf(
            ChatMessage("system", "trusted policy"),
            ChatMessage("user", "ordinary user question"),
            ChatMessage("user_local", "offline-origin sensitive question $sentinel"),
            ChatMessage("assistant", "regular remote assistant answer"),
            ChatMessage("assistant_local", "device observation $sentinel"),
            ChatMessage("tool", "private tool observation $sentinel"),
            ChatMessage("assistant", "(L0:local) $sentinel"),
            ChatMessage("assistant", "[L0 · no provider enabled] offline tool status"),
            ChatMessage("assistant",
                "(L7:cloud) [Local-only observations — document contents NOT sent to the AI provider.] $sentinel")
        )
        val wire = ChatClient().wireMessages(raw)
        assertEquals(3, wire.size)
        assertEquals(listOf("system", "user", "assistant"), wire.map { it.role })
        assertTrue(wire.any { it.content == "regular remote assistant answer" })
        assertFalse(wire.any { it.content.contains(sentinel) })
    }

    @Test
    fun `stale interrupted Work imports are recovered without deleting active files`() {
        val root = tempDir("recover_imports")
        val ws = WorksStore(root)
        val work = ws.createWork("manuals")
        val actual = File(root, "ready.txt").apply { writeText("valid bytes") }
        val good = ws.addFile(work, actual, "ready.txt")
        val wd = File(root, work)
        val staleId = "fabcdef12"
        val stalePart = File(wd, ".$staleId.part").apply { writeText("partial") }
        val orphanLabel = File(wd, "$staleId.name").apply { writeText("orphan") }
        val fresh = File(wd, ".f12345678.part").apply { writeText("in progress") }
        val old = System.currentTimeMillis() - 172_800_000L
        assertTrue(stalePart.setLastModified(old))
        assertTrue(orphanLabel.setLastModified(old))

        assertEquals(2, ws.recoverInterruptedImports())
        assertFalse(stalePart.exists())
        assertFalse(orphanLabel.exists())
        assertTrue("fresh import must survive", fresh.exists())
        assertTrue("committed document must survive", File(wd, good.fileId).isFile)
        assertTrue("valid label must survive", File(wd, "${good.fileId}.name").exists())
        assertEquals(1, ws.files(work).size)
        assertEquals(0, ws.recoverInterruptedImports())
        assertEquals("ready.txt", WorksStore(root).files(work).single().filename)
    }

    @Test
    fun `Work import recovery refuses negative age and leaves files unchanged`() {
        val root = tempDir("invalid_recovery_age")
        val ws = WorksStore(root)
        val work = ws.createWork("sensitive")
        val candidate = File(root, work).resolve(".fabc456.part")
            .apply { writeText("incomplete") }
        try {
            ws.recoverInterruptedImports(-1)
            fail("negative recovery age should be rejected")
        } catch (_: IllegalArgumentException) {}
        assertTrue(candidate.exists())
    }

    @Test
    fun `concurrent chat append and overlay history reads never see torn messages`() {
        val root = tempDir("chat_concurrency")
        val store = ChatSessions(root)
        val id = store.create("shared", null)
        val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val observer = Thread {
            while (!finished.get()) {
                try {
                    val entries = store.load(id)
                    if (entries.any { it.role != "user_cloud" ||
                        !it.content.matches(Regex("message-[0-9]+")) }) {
                        errors.add("torn or unexpected overlay message")
                        return@Thread
                    }
                } catch (e: Exception) {
                    errors.add("concurrent history read failed: " + e.javaClass.simpleName)
                    return@Thread
                }
            }
        }
        observer.start()
        try {
            repeat(250) { store.append(id, ChatMessage("user_cloud", "message-$it")) }
        } finally {
            finished.set(true)
            observer.join(5000)
        }
        assertFalse("overlay poll must stop", observer.isAlive)
        assertTrue(errors.joinToString("; "), errors.isEmpty())
        assertEquals(250, store.load(id).size)
        assertEquals(250, store.load(id).map { it.content }.toSet().size)
    }
}
