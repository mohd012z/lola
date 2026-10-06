package com.msa.lola.gguf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class GgufInspectorTest {
    @Test fun rejectsNonGgufMagic() {
        val inspector = GgufInspector()
        val result = inspector.inspect(ByteArrayInputStream(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
        assertFalse(result.valid)
    }

    @Test fun readsMinimalV3HeaderWithoutMutatingInput() {
        val bytes = minimalHeader(version = 3, tensorCount = 7, metadataCount = 11)
        val inspector = GgufInspector()
        val result = inspector.inspect(ByteArrayInputStream(bytes))
        assertTrue(result.valid)
        assertEquals(3, result.version)
        assertEquals(7L, result.tensorCount)
        assertEquals(11L, result.metadataCount)
        assertEquals("GGUF", result.magic)
    }

    private fun minimalHeader(version: Int, tensorCount: Long, metadataCount: Long): ByteArray {
        fun le32(v: Int) = byteArrayOf(
            (v and 0xff).toByte(), ((v ushr 8) and 0xff).toByte(),
            ((v ushr 16) and 0xff).toByte(), ((v ushr 24) and 0xff).toByte()
        )
        fun le64(v: Long) = ByteArray(8) { i -> ((v ushr (8 * i)) and 0xff).toByte() }
        return "GGUF".toByteArray(Charsets.US_ASCII) + le32(version) + le64(tensorCount) + le64(metadataCount)
    }
}
