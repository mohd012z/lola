package com.msa.lola.works

import com.msa.lola.chat.DocumentReadResult
import com.msa.lola.chat.DocumentReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Works corpus engine (Anam: "how to import any document in folder?"). Pure
 * JVM — a temp dir + a fake reader, no Android/SAF/OCR on the classpath.
 */
class DocumentWorksTest {

    /** Reader that reads .txt files as Text and everything else as Unreadable. */
    private class FakeReader : DocumentReader {
        override fun read(file: File): DocumentReadResult =
            when (file.extension.lowercase()) {
                "txt" -> DocumentReadResult.Text("hello from ${file.name}", 0, truncated = false)
                "md" -> DocumentReadResult.Text("markdown body", 0, truncated = false)
                "png" -> DocumentReadResult.OcrNeeded("image_ocr_not_yet_built")
                else -> DocumentReadResult.Unreadable("format_not_supported:.${file.extension}")
            }
    }
    private fun tmpTree(): File {
        val dir = Files.createTempDirectory("works").toFile()
        File(dir, "a.txt").writeText("x")
        File(dir, "notes.md").writeText("y")
        File(dir, "scan.png").writeText("z")
        File(dir, "ignore.bin").writeText("b") // not in SUPPORTED
        val sub = File(dir, "sub"); sub.mkdirs()
        File(sub, "deep.txt").writeText("d")   // recursion
        return dir
    }

    @Test
    fun importTree_readsSupportedRecursivelyAndSkipsUnsupported() {
        val dir = tmpTree()
        val corpus = DocumentWorks().importTree(dir, FakeReader())
        // 4 supported files (a.txt, notes.md, scan.png, sub/deep.txt); ignore.bin skipped
        assertEquals(4, corpus.docs.size)
        // 3 read as Text (a.txt, notes.md, deep.txt); scan.png -> OcrNeeded (not read)
        assertEquals(3, corpus.readCount)
        assertEquals(1, corpus.skippedCount)
        // ${docs.size} is the count (the summary uses braces — see DocumentWorks)
        assertTrue("summary was: ${corpus.summary}",
            corpus.summary.contains("3/4 documents read"))
    }

    @Test
    fun importTree_reportsPerDocOutcomes() {
        val dir = tmpTree()
        val corpus = DocumentWorks().importTree(dir, FakeReader())
        val png = corpus.docs.first { it.name == "scan.png" }
        assertFalse(png.ok)
        assertTrue(png.detail.startsWith("needs OCR"))
        val txt = corpus.docs.first { it.name == "a.txt" }
        assertTrue(txt.ok)
        assertTrue(txt.text.startsWith("hello from a.txt"))
    }

    @Test
    fun promptContext_includesReadDocsAndIsEmptyWhenNoneRead() {
        val dir = tmpTree()
        val corpus = DocumentWorks().importTree(dir, FakeReader())
        val ctx = DocumentWorks().promptContext(corpus)
        assertTrue(ctx.contains("a.txt"))
        assertTrue(ctx.contains("markdown body"))
        assertFalse("OCR-needed doc must not be in context", ctx.contains("scan.png"))

        val empty = DocumentWorks.Corpus(emptyList(), 0, 0, 0)
        assertEquals("", DocumentWorks().promptContext(empty))
    }

    @Test
    fun promptContext_respectsTotalBudget() {
        val corpus = DocumentWorks.Corpus(
            docs = listOf(
                DocumentWorks.WorkDoc("big.txt", true, "read offline", 10, "B".repeat(10)),
                DocumentWorks.WorkDoc("second.txt", true, "read offline", 10, "S".repeat(10)),
            ),
            readCount = 2,
            skippedCount = 0,
            totalChars = 20,
        )
        // Tiny budget: only the first section (and part of it) fits.
        val ctx = DocumentWorks().promptContext(corpus, maxTotal = 30)
        assertTrue(ctx.contains("big.txt"))
        assertFalse("second doc must be cut by the total budget", ctx.contains("second.txt"))
    }
}
