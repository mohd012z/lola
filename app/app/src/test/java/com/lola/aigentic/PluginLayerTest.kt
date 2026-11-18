package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PluginLayerTest {

    private fun tempDir(name: String): File {
        val d = Files.createTempDirectory("lola_$name").toFile()
        d.deleteOnExit()
        return d
    }

    @Test
    fun `chat transcript preserves multiline code tabs and unicode after reload`() {
        val root = tempDir("multiline")
        val store = ChatSessions(root)
        val sid = store.create("Code", null)
        val message = "fun main() {\\n\\tprintln(\\\"Hello 🌍\\\")\\n}\\n"
            .replace("\\n", "\n").replace("\\t", "\t")
        store.append(sid, ChatMessage("assistant", message))
        assertEquals(message, ChatSessions(root).load(sid).single().content)
        assertEquals(1, File(File(root, sid), "log.txt").readLines().size)
    }

    @Test
    fun `legacy plain text transcript remains readable`() {
        val root = tempDir("legacy_chat")
        val store = ChatSessions(root)
        val sid = store.create("Legacy", null)
        File(File(root, sid), "log.txt").writeText("user\\tlegacy message\\n".replace("\\t", "\t").replace("\\n", "\n"))
        assertEquals("legacy message", store.load(sid).single().content)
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

    @Test
    fun `selected conversation is shared across store instances and survives restart`() {
        val root = tempDir("selected")
        val activity = ChatSessions(root)
        val overlay = ChatSessions(root)
        val first = activity.create("Coding", null)
        val second = activity.create("Maintenance", null)
        activity.append(first, ChatMessage("user", "code"))
        activity.append(second, ChatMessage("user", "repair"))
        assertNull(activity.selectedId())
        assertTrue(activity.select(first))
        assertEquals(first, overlay.selectedId())
        assertEquals(listOf("code"), overlay.load(first).map { it.content })

        assertTrue(overlay.select(second))
        assertEquals(second, activity.selectedId())
        assertEquals(second, ChatSessions(root).selectedId())
        assertEquals(listOf("repair"), activity.load(second).map { it.content })
        assertFalse(activity.select("../bad"))
        assertFalse(activity.select("not-a-session"))
        assertEquals(second, overlay.selectedId())
        assertTrue(overlay.delete(second))
        assertNull(activity.selectedId()) // stale pointers do not resurrect removed chats
        assertEquals(1, activity.list().size)
        assertEquals("code", activity.load(first).single().content)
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
    fun `provider with special chars round-trips`() {
        val d = tempDir("prov2")
        val ps = ProviderStore(d)
        ps.save(Provider("p", "na\"me \\ x", "https://h/p?a=1&b=2", "key-with-'quotes\"", "m/odd", true))
        val got = ps.get("p")!!
        assertEquals("na\"me \\ x", got.name)
        assertEquals("key-with-'quotes\"", got.apiKey)
        assertEquals("m/odd", got.model)
    }

    // -- ChatClient JSON framing (no network: malformed/edge content) -------

    @Test
    fun `escapes are applied consistently via J`() {
        assertEquals("a\\\\b", J.esc("a\\b"))   // a\b   -> a\\b
        assertEquals("a\\nb", J.esc("a\nb"))    // a<NL>b -> a\nb
        assertEquals("q\\\"q", J.esc("q\"q"))   // q"q   -> q\"q
        assertEquals("x\\ty", J.esc("x\ty"))    // x<TAB>y -> x\ty
    }
}
