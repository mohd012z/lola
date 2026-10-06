package com.msa.lola.gguf

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GgufMetadataArrayTest {
    @Test fun readsTokenizerStyleStringArray() {
        val bytes = ggufWithArray("tokenizer.ggml.tokens", 8, listOf("hello", "world"))
        val result = GgufMetadataReader(maxArrayElements = 16).read(ByteArrayInputStream(bytes))

        assertTrue(result.valid)
        assertEquals(listOf("hello", "world"), result.values["tokenizer.ggml.tokens"])
    }

    @Test fun rejectsOversizedArrayBeforeAllocation() {
        val out = base("tokenizer.ggml.tokens")
        u32(out, 9)
        u32(out, 8)
        u64(out, 1_000_000)
        val result = GgufMetadataReader(maxArrayElements = 32).read(ByteArrayInputStream(out.toByteArray()))

        assertFalse(result.valid)
        assertTrue(result.error.orEmpty().contains("array", ignoreCase = true))
        assertTrue(result.error.orEmpty().contains("limit", ignoreCase = true))
    }

    private fun ggufWithArray(key: String, elementType: Int, values: List<String>): ByteArray {
        val out = base(key)
        u32(out, 9)
        u32(out, elementType)
        u64(out, values.size.toLong())
        values.forEach { string(out, it) }
        return out.toByteArray()
    }

    private fun base(key: String) = ByteArrayOutputStream().apply {
        write("GGUF".toByteArray())
        u32(this, 3)
        u64(this, 0)
        u64(this, 1)
        string(this, key)
    }

    private fun string(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        u64(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun u32(out: ByteArrayOutputStream, value: Int) {
        repeat(4) { out.write((value ushr (8 * it)) and 0xff) }
    }

    private fun u64(out: ByteArrayOutputStream, value: Long) {
        repeat(8) { out.write(((value ushr (8 * it)) and 0xff).toInt()) }
    }
}
