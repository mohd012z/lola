package com.msa.lola.gguf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class GgufMetadataReaderTest {
    @Test fun readsStringAndUint32Metadata() {
        val bytes = ggufV3(
            listOf(
                Entry("general.architecture", TYPE_STRING, stringValue("qwen2")),
                Entry("qwen2.context_length", TYPE_UINT32, le32(32768))
            )
        )
        val result = GgufMetadataReader().read(ByteArrayInputStream(bytes))
        assertTrue(result.valid)
        assertEquals("qwen2", result.values["general.architecture"])
        assertEquals(32768L, result.values["qwen2.context_length"])
    }

    @Test fun rejectsOversizedMetadataStringBeforeAllocation() {
        val out = ByteArrayOutputStream()
        out.write(header(metadataCount = 1))
        writeString(out, "general.name")
        out.write(le32(TYPE_STRING))
        out.write(le64(70L * 1024L * 1024L))
        val result = GgufMetadataReader(maxStringBytes = 1024 * 1024).read(ByteArrayInputStream(out.toByteArray()))
        assertFalse(result.valid)
        assertTrue(result.error.orEmpty().contains("limit", ignoreCase = true))
    }

    private data class Entry(val key: String, val type: Int, val encodedValue: ByteArray)

    private fun ggufV3(entries: List<Entry>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(header(metadataCount = entries.size.toLong()))
        entries.forEach { entry ->
            writeString(out, entry.key)
            out.write(le32(entry.type))
            out.write(entry.encodedValue)
        }
        return out.toByteArray()
    }

    private fun header(metadataCount: Long) =
        "GGUF".toByteArray(Charsets.US_ASCII) + le32(3) + le64(0) + le64(metadataCount)

    private fun stringValue(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return le64(bytes.size.toLong()) + bytes
    }

    private fun writeString(out: ByteArrayOutputStream, value: String) = out.write(stringValue(value))

    private fun le32(v: Int) = byteArrayOf(
        (v and 0xff).toByte(), ((v ushr 8) and 0xff).toByte(),
        ((v ushr 16) and 0xff).toByte(), ((v ushr 24) and 0xff).toByte()
    )

    private fun le64(v: Long) = ByteArray(8) { i -> ((v ushr (8 * i)) and 0xff).toByte() }

    companion object {
        private const val TYPE_UINT32 = 4
        private const val TYPE_STRING = 8
    }
}
