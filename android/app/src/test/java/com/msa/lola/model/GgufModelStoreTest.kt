package com.msa.lola.model

import java.io.ByteArrayInputStream
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GgufModelStoreTest {
    @Test fun importsValidGgufAndRestoresActiveModel() {
        val root = Files.createTempDirectory("lola-models").toFile()
        val store = GgufModelStore(root)
        val bytes = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 1, 2, 3)
        val model = store.import("tiny.gguf", ByteArrayInputStream(bytes))
        assertEquals("tiny.gguf", model.file.name)
        assertEquals(model.file.canonicalPath, GgufModelStore(root).active()?.canonicalPath)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonGgufExtension() {
        GgufModelStore(Files.createTempDirectory("lola-models").toFile())
            .import("bad.bin", ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidGgufHeader() {
        GgufModelStore(Files.createTempDirectory("lola-models").toFile())
            .import("bad.gguf", ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)))
    }

    @Test fun reportsCopiedBytes() {
        val root = Files.createTempDirectory("lola-models").toFile()
        val bytes = byteArrayOf(71, 71, 85, 70, 1, 2, 3)
        val progress = mutableListOf<Long>()
        GgufModelStore(root).import("tiny.gguf", ByteArrayInputStream(bytes)) { progress.add(it) }
        assertEquals(listOf(7L), progress)
    }

    @Test fun missingActiveFileFailsClosed() {
        val root = Files.createTempDirectory("lola-models").toFile()
        root.mkdirs()
        java.io.File(root, ".active").writeText("missing.gguf")
        assertNull(GgufModelStore(root).active())
    }
}