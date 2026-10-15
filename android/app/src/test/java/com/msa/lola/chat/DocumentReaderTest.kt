package com.msa.lola.chat

import com.msa.lola.cloud.CloudProviderPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Offline document reading + cloud presets — the pure-JVM slice of the
 * "attach files on chat / offline AI reads documents" feature. The pdfbox
 * seam is exercised here with fakes; the on-device AAR path (PDFTextStripper
 * really extracting text) rides the Android build + connected check.
 */
class DocumentReaderTest {

    @get:Rule val dir = TemporaryFolder()

    private class FakePdf(private val text: String?) : PdfDocumentText {
        override fun extractText(file: File): String? = text
    }

    @Test fun `plain text files read verbatim`() {
        val f = dir.newFile("notes.txt")
        f.writeText("hello offline world")
        val r = OfflineDocumentReader().read(f)
        assertTrue(r is DocumentReadResult.Text)
        (r as DocumentReadResult.Text).let {
            assertEquals("hello offline world", it.text)
            assertEquals(19, it.totalChars)
            assertFalse(it.truncated)
        }
    }

    @Test fun `pdf with a text layer extracts on device`() {
        val f = dir.newFile("doc.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte(), 0x44.toByte(), 0x46.toByte())) // %PDF...
        val r = OfflineDocumentReader(FakePdf("extracted page text")).read(f)
        assertTrue(r is DocumentReadResult.Text)
        assertEquals("extracted page text", (r as DocumentReadResult.Text).text)
    }

    @Test fun `scanned pdf without a text layer reports ocr needed not a crash`() {
        val f = dir.newFile("scan.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte()))
        val r = OfflineDocumentReader(FakePdf("")).read(f)
        assertTrue(r is DocumentReadResult.OcrNeeded)
        assertEquals("pdf_no_text_layer_scan_ocr_next", (r as DocumentReadResult.OcrNeeded).reason)
    }

    @Test fun `images report ocr needed as the next slice`() {
        val f = dir.newFile("photo.jpg")
        f.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        val r = OfflineDocumentReader().read(f)
        assertTrue(r is DocumentReadResult.OcrNeeded)
    }

    @Test fun `unsupported formats degrade with a reason`() {
        val f = dir.newFile("blob.zip")
        f.writeBytes(byteArrayOf(0x50.toByte(), 0x4B.toByte()))
        val r = OfflineDocumentReader().read(f)
        assertTrue(r is DocumentReadResult.Unreadable)
        assertTrue((r as DocumentReadResult.Unreadable).reason.startsWith("format_not_supported"))
    }

    @Test fun `missing file is unreadable not a throw`() {
        val r = OfflineDocumentReader().read(File(dir.root, "nope.txt"))
        assertTrue(r is DocumentReadResult.Unreadable)
        assertEquals("file_missing", (r as DocumentReadResult.Unreadable).reason)
    }

    @Test fun `empty text file is unreadable`() {
        val f = dir.newFile("blank.md"); f.writeText("   ")
        val r = OfflineDocumentReader().read(f)
        assertTrue(r is DocumentReadResult.Unreadable)
        assertEquals("empty_file", (r as DocumentReadResult.Unreadable).reason)
    }

    @Test fun `attachDocumentToPrompt labels the source and truncates over budget`() {
        val short = attachDocumentToPrompt("explain this", "a.txt", "small content")
        assertTrue(short.contains("[Attached document: a.txt"))
        assertTrue(short.contains("small content"))
        assertFalse(short.contains("truncated"))

        val big = "x".repeat(DOCUMENT_CONTEXT_BUDGET_CHARS + 500)
        val out = attachDocumentToPrompt("q", "big.txt", big)
        assertTrue(out.contains("[... document truncated to first $DOCUMENT_CONTEXT_BUDGET_CHARS of ${big.length} chars ...]"))
        // the body is exactly the budget of chars — not one more
        val body = out.substringAfter("[Attached document: big.txt (offline read, on-device text extraction)]\n")
            .substringBefore("\n[... document truncated")
        assertEquals(DOCUMENT_CONTEXT_BUDGET_CHARS, body.length)
    }

    @Test fun `importFile copies into the imports folder with a safe name`() {
        val src = dir.newFile("My Report (final).txt"); src.writeText("data")
        val dest = File(dir.root, "imports")
        val stored = ImportFolder.importFile(src, dest)
        assertTrue(stored.exists())
        assertTrue(stored.parentFile!!.name == "imports")
        assertFalse(stored.name.contains(" ") || stored.name.contains("("))
        assertEquals("data", stored.readText())
    }

    @Test fun `cloud presets are team-first and openai lives in the presets file`() {
        val all = CloudProviderPresets.ALL
        assertEquals(3, all.size)
        assertEquals("minda", all[0].id)
        assertTrue(all.any { it.id == "openai" && it.baseUrl == "https://api.openai.com/v1" && it.model == "gpt-4o-mini" })
        assertTrue(all.any { it.id == "groq" })
        // every preset https base url (the factory skip policy requires it)
        all.forEach { assertTrue(it.baseUrl.startsWith("https://")) }
    }
}
