package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File

class GgufTest {
    private val meta = mapOf(
        "general.architecture" to "llama",
        "general.basename" to "TinyLlama",
        "general.organization" to "TinyLlama",
        "general.version" to "v1.0",
        "general.alignment" to 32L,
        "llama.context_length" to 2048L,
        "llama.block_count" to 22L,
        "tokenizer.ggml.model" to "llama",
        "tokenizer.ggml.tokens" to listOf("", "[UNK]", "[PAD]"),
        "flags" to true,
        "rate" to 0.5f
    )
    private fun tensors(n: Int) = (0 until n).map { Gguf.TensorInfo("t$it", 2, longArrayOf(4, 8), 2, 0L) }

    @Test
    fun roundtripMetadataAndTensors() {
        val buf = GgufTestWriter.build(3, meta, tensors(201))
        val m = Gguf.parseHeader(buf.toFile("x"))
        assertEquals(3, m.version)
        assertEquals(201L, m.tensorCount)
        assertEquals(201, m.tensors.size)
        assertEquals("llama", m.architecture)
        assertEquals("TinyLlama", m.metadata["general.basename"])
        assertEquals(listOf("", "[UNK]", "[PAD]"), m.metadata["tokenizer.ggml.tokens"])
        assertEquals(2048L, m.contextLength)
        assertTrue(m.issues.isEmpty())
    }

    private fun ByteArray.toFile(name: String): File {
        val prefix = if (name.length < 3) name + "gguf" else name
        return File.createTempFile(prefix, ".gguf").apply { writeBytes(this@toFile); deleteOnExit() }
    }

    @Test
    fun totalParamsIsProductSum() {
        val t = listOf(Gguf.TensorInfo("a", 2, longArrayOf(2, 3), 2, 0), Gguf.TensorInfo("b", 1, longArrayOf(7), 0, 0))
        val m = Gguf.parseHeader(GgufTestWriter.build(3, mapOf("general.architecture" to "llama"), t).toFile("x"))
        assertEquals(2L * 3 + 7, m.totalParams)
    }

    @Test
    fun badMagicRejected() {
        val buf = GgufTestWriter.build(3, emptyMap(), emptyList())
        buf[0] = 'X'.code.toByte()
        try { Gguf.parseHeader(buf.toFile("x")); fail("no error") } catch (e: Gguf.GgufError) { assertTrue(e.message!!.contains("bad GGUF magic")) }
    }

    @Test
    fun truncatedRejected() {
        val buf = GgufTestWriter.build(3, meta, tensors(5))
        try { Gguf.parseHeader(buf.copyOf(30).toFile("x")); fail("no error") } catch (e: Gguf.GgufError) { assertTrue(e.message!!.contains("truncated")) }
    }

    @Test
    fun parseLimitEnforced() {
        val big = GgufTestWriter.build(3, mapOf("general.architecture" to "llama", "tok" to (0 until 5000).map { it.toString() }), tensors(10))
        try { Gguf.parseHeader(big.toFile("x"), limit = 512); fail("no error") } catch (e: Gguf.GgufError) { assertTrue(e.message!!.contains("parse limit")) }
    }

    @Test
    fun unknownVersionFlaggedNotFatal() {
        val m = Gguf.parseHeader(GgufTestWriter.build(99, mapOf("general.architecture" to "llama")).toFile("x"))
        assertTrue(m.issues.any { it.contains("unsupported version 99") })
    }

    /**
     * CROSS-LANGUAGE proof against the REAL artifact: the 2 MB head slice of
     * TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf
     * (contains the complete header: 23 KV + 201 tensor descriptors). The
     * Python reader (lola_gguf.py) parsed the same bytes to
     * version=3, tensors=201, kv=23, arch=llama, ctx=2048, file_type=15,
     * total_params=1,100,048,384. The Kotlin reader must agree field-for-field.
     * Skipped when the fixture is not present (it is committed to the repo).
     */
    @Test
    fun realTinyLlamaSliceMatchesPythonParser() {
        val fixture = File("src/test/resources/tinyllama-1.1b-head-2mb.gguf")
        assumeTrue("real-artifact fixture not present", fixture.isFile)
        // LFS guard: the fixture is a *.gguf LFS object. If the checkout did not
        // materialize it, the file is a ~132-byte pointer (first bytes "version
        // https://git-lfs.github.com"), not the "GGUF" magic — a pointer is still
        // isFile=true, so without this guard parseHeader would read the pointer
        // text and the test would go red in CI. Skip it, like an absent fixture.
        val head = fixture.inputStream().use { it.readNBytes(4) }
        assumeTrue("fixture is an unmaterialized LFS pointer", head == "GGUF".toByteArray())
        val m = Gguf.parseHeader(fixture)
        assertEquals(3, m.version)
        assertEquals(201L, m.tensorCount)
        assertEquals(23L, m.metadataKvCount)
        assertEquals("llama", m.architecture)
        assertEquals(2048L, m.contextLength)
        assertEquals(15, m.fileType)
        assertEquals(1100048384L, m.totalParams)
        assertTrue(m.issues.isEmpty())
        assertEquals("output.weight", m.tensors[0].name)
        assertTrue(m.tensors[0].dimensions.contentEquals(longArrayOf(2048, 32000)))
        assertEquals("output_norm.weight", m.tensors.last().name)
        assertEquals(32000, (m.metadata["tokenizer.ggml.tokens"] as? List<*>)?.size)
    }

    /** Optional: run against a full 638 MB model if one is on disk (not committed). */
    @Test
    fun realFullModelIfPresent() {
        val full = File(System.getProperty("gguf.full.path", "/opt/data/cache/scratch/tinyllama-full.gguf"))
        assumeTrue("full model not on disk", full.isFile)
        val m = Gguf.parseHeader(full)
        assertEquals(1100048384L, m.totalParams)
        assertEquals(201L, m.tensorCount)
        assertTrue(m.issues.isEmpty())
    }
}
