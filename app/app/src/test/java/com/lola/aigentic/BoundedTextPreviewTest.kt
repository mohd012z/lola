package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class BoundedTextPreviewTest {
    @Test
    fun `small UTF8 text preview is complete`() {
        val preview = BoundedTextPreview.read(ByteArrayInputStream("Hello ☺".toByteArray()))
        assertEquals("Hello ☺", preview.text)
        assertFalse(preview.truncated)
    }

    @Test
    fun `long input has hard byte cap and is marked truncated`() {
        val bytes = ByteArray(BoundedTextPreview.MAX_BYTES * 50) { 'a'.code.toByte() }
        val preview = BoundedTextPreview.read(ByteArrayInputStream(bytes))
        assertEquals(BoundedTextPreview.MAX_BYTES, preview.bytesRead)
        assertEquals(BoundedTextPreview.MAX_CHARS, preview.text.length)
        assertTrue(preview.truncated)
    }

    @Test
    fun `binary input is labeled without leaking content`() {
        val preview = BoundedTextPreview.read(ByteArrayInputStream(byteArrayOf(1, 0, 3)))
        assertEquals("[binary content; text preview unavailable]", preview.text)
        assertFalse(preview.truncated)
    }

    @Test
    fun `stream reads never exceed configured cap plus one byte`() {
        val limit = 256
        var readCount = 0
        val input = object : InputStream() {
            override fun read(): Int {
                readCount++
                return 65
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = minOf(len, 16)
                java.util.Arrays.fill(b, off, off + n, 65.toByte())
                readCount += n
                return n
            }
        }
        val preview = BoundedTextPreview.read(input, limit)
        assertEquals(limit, preview.bytesRead)
        assertEquals(limit + 1, readCount)
        assertTrue(preview.truncated)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects zero preview limit`() {
        BoundedTextPreview.read(ByteArrayInputStream(byteArrayOf()), 0)
    }
}
