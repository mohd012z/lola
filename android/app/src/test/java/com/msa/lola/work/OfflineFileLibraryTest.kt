package com.msa.lola.work

import java.io.ByteArrayInputStream
import java.nio.file.Files
import org.junit.Test
import org.junit.Assert.*

class OfflineFileLibraryTest {
    private fun useLibrary(block: (OfflineFileLibrary) -> Unit) {
        val dir = Files.createTempDirectory("lola-files").toFile()
        try { block(OfflineFileLibrary(dir)) } finally { dir.deleteRecursively() }
    }
    @Test fun importSearchAndDedup() = useLibrary { lib ->
        val text = "first\ncompressor pressure 7 bar"
        assertTrue(lib.add("manual.txt", text.byteInputStream()))
        assertFalse(lib.add("manual.txt", text.byteInputStream()))
        assertEquals(1, lib.count())
        val hit = lib.search("compressor pressure").single()
        assertEquals("manual.txt", hit.source)
        assertEquals(2, hit.line)
        assertEquals(2, hit.score)
    }
    @Test fun noMatches() = useLibrary { lib ->
        lib.add("notes.md", "wave ball".byteInputStream())
        assertTrue(lib.search("unknown").isEmpty())
    }
    @Test fun utf16() = useLibrary { lib ->
        val data = byteArrayOf(-1,-2) + "pressure".toByteArray(Charsets.UTF_16LE)
        assertTrue(lib.add("notes.txt", data.inputStream()))
        assertEquals(1, lib.search("pressure").size)
    }
    @Test(expected = IllegalArgumentException::class) fun binaryRejected() = useLibrary { lib ->
        lib.add("notes.txt", byteArrayOf(65,0,66).inputStream())
    }
    @Test(expected = IllegalArgumentException::class) fun unsupported() = useLibrary { lib ->
        lib.add("notes.pdf", "fake".byteInputStream())
    }
    @Test(expected = IllegalArgumentException::class) fun oversized() = useLibrary { lib ->
        lib.add("big.txt", ByteArrayInputStream(ByteArray(1024*1024+1)))
    }
    @Test fun cancelledDoesNotPublish() = useLibrary { lib ->
        try { lib.add("notes.txt", "test".byteInputStream()) { throw java.io.InterruptedIOException() }; fail() }
        catch (_: java.io.InterruptedIOException) { assertEquals(0, lib.count()) }
    }
    @Test fun sourceLabelsAndClear() = useLibrary { lib ->
        lib.add("notes.txt", "pressure".byteInputStream())
        assertTrue(OfflineFileLibrary.prompt("pressure?", lib.search("pressure")).contains("[notes.txt:L1]"))
        assertEquals(1, lib.clear())
        assertTrue(lib.search("pressure").isEmpty())
    }
}
