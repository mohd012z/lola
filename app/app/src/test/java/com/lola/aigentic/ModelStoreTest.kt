package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File

class ModelStoreTest {
    private fun src(dir: File, name: String = "tinyllama-test.gguf"): File {
        val meta = mapOf(
            "general.architecture" to "llama",
            "general.basename" to "TinyLlama",
            "general.organization" to "TinyLlama",
            "general.version" to "v1.0",
            "llama.context_length" to 2048L
        )
        val t = (0 until 10).map { Gguf.TensorInfo("t$it", 2, longArrayOf(4, 8), 2, 0) }
        val f = File(dir, name)
        f.outputStream().use { it.write(GgufTestWriter.build(3, meta, t)) }
        return f
    }

    @Test
    fun importListGetRemove() {
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val store = ModelStore(tmp)
        val rec = store.importModel(src(tmp, "upload.gguf"), filename = "tinyllama-1.1b-chat.gguf")
        assertTrue(rec.modelId.startsWith("tinyllama"))
        assertEquals(rec.filename, "tinyllama-1.1b-chat.gguf")
        assertEquals(64, rec.sha256.length)
        assertEquals(3, rec.version)
        assertEquals("llama", rec.architecture)
        assertEquals(10L, rec.tensorCount)
        assertEquals(listOf(rec.modelId), store.listModels().map { it.modelId })
        val got = store.get(rec.modelId)
        assertTrue(got != null && got!!.tensorCount == 10L)
        assertTrue(File(rec.path).isFile)
        assertTrue(store.remove(rec.modelId))
        assertNull(store.get(rec.modelId))
        assertFalse(store.remove(rec.modelId))
        tmp.deleteRecursively()
    }

    @Test
    fun exactDuplicateRefused() {
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val store = ModelStore(tmp)
        val a = src(tmp)
        store.importModel(a, modelId = "dup")
        try { store.importModel(a, modelId = "dup"); fail("no error") }
        catch (e: ModelStore.StoreError) { assertTrue(e.message!!.contains("identical model already imported")) }
        tmp.deleteRecursively()
    }

    @Test
    fun collisionGetsSuffix() {
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val store = ModelStore(tmp)
        val first = store.importModel(src(tmp))
        val second = store.importModel(src(tmp))
        assertTrue(first.modelId != second.modelId)
        assertEquals(2, store.listModels().size)
        tmp.deleteRecursively()
    }

    @Test
    fun rejectsNonGguf() {
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val fake = File(tmp, "fake.gguf"); fake.writeBytes("not a gguf file at all".toByteArray())
        try { ModelStore(tmp).importModel(fake); fail("no error") }
        catch (e: Gguf.GgufError) { assertTrue(e.message!!.contains("bad GGUF magic")) }
        tmp.deleteRecursively()
    }

    @Test
    fun rejectsUnknownVersion() {
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val bad = File(tmp, "bad.gguf")
        bad.outputStream().use { it.write(GgufTestWriter.build(99, mapOf("general.architecture" to "llama"))) }
        try { ModelStore(tmp).importModel(bad); fail("no error") }
        catch (e: ModelStore.StoreError) { assertTrue(e.message!!.contains("unsupported GGUF version")) }
        tmp.deleteRecursively()
    }

    @Test
    fun idTraversalRefused() {
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val store = ModelStore(tmp)
        val s = src(tmp)
        try { store.importModel(s, modelId = "../escape"); fail("no error") }
        catch (e: ModelStore.StoreError) { assertTrue(e.message!!.contains("invalid model id")) }
        tmp.deleteRecursively()
    }

    @Test
    fun fullRealModelIfPresent() {
        val full = File("/opt/data/cache/scratch/tinyllama-full.gguf")
        assumeTrue("full model not on disk", full.isFile)
        val tmp = File.createTempFile("store", "").apply { delete(); mkdirs() }
        val store = ModelStore(tmp)
        val rec = store.importModel(full, filename = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf")
        assertEquals("9fecc3b3cd76bba89d504f29b616eedf7da85b96540e490ca5824d3f7d2776a0", rec.sha256)
        assertEquals(201L, rec.tensorCount)
        assertEquals(1100048384L, rec.totalParams)
        assertEquals(668788096L, rec.sizeBytes)
        assertTrue(store.remove(rec.modelId))
        tmp.deleteRecursively()
    }
}
