package com.msa.lola.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * On-device OCR wiring for scanned documents — the pure-JVM slice of
 * "how does the offline AI read SCANNED documents?". The reader's OCR branches
 * (scanned PDF -> per-page render + OCR; image -> OCR) are exercised with
 * fakes; the real ML Kit + pdfbox rendering paths ride the Android build +
 * connected check. Robolectric provides a working `android.graphics.Bitmap`
 * (create/recycle) under the JVM.
 */
@RunWith(RobolectricTestRunner::class)
class DocumentOcrTest {

    @get:Rule val dir = TemporaryFolder()

    private class FakePdf(private val text: String?) : PdfDocumentText {
        override fun extractText(file: File): String? = text
    }

    private class FakeOcr(private val text: String?) : DocumentOcr {
        var imageCalls = 0
        var bitmapCalls = 0
        override fun read(file: File): String? {
            imageCalls++
            return text
        }
        override fun read(bitmap: Bitmap, page: Int): String? {
            bitmapCalls++
            return text
        }
    }

    private class FakeRenderer(private val pages: Int, private val text: String? = "page") : PdfPageRenderer {
        override fun pageCount(file: File): Int = pages
        override fun renderPage(file: File, pageIndex: Int): Bitmap? =
            if (pageIndex < pages) Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) else null
    }

    @Test fun `scanned pdf with no text layer is ocr-d page by page`() {
        val f = dir.newFile("scan.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte()))
        // OCR is faked per-page by the renderer's page number (1-based)
        val ocr = object : DocumentOcr {
            override fun read(file: File): String? = null
            override fun read(bitmap: Bitmap, page: Int): String? = "page $page text"
        }
        val r = OfflineDocumentReader(FakePdf(""), ocr, FakeRenderer(pages = 2)).read(f)
        assertTrue("expected OCR text, got $r", r is DocumentReadResult.Text)
        (r as DocumentReadResult.Text).let {
            // 2 pages, each labelled with its 1-based page number, newline-joined
            assertEquals("page 1 text\npage 2 text", it.text)
        }
    }

    @Test fun `scanned pdf accumulates multiple pages up to budget`() {
        val f = dir.newFile("scan2.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte()))
        val ocr = FakeOcr("page text")
        val r = OfflineDocumentReader(FakePdf(""), ocr, FakeRenderer(pages = 3)).read(f)
        (r as DocumentReadResult.Text).let {
            // 3 pages, each "page text", joined with a newline separator
            assertEquals(3, it.text.split("\n").size)
        }
    }

    @Test fun `scanned pdf where ocr finds nothing degrades to ocr needed`() {
        val f = dir.newFile("blankscan.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte()))
        val r = OfflineDocumentReader(FakePdf(""), FakeOcr(null), FakeRenderer(pages = 2)).read(f)
        assertTrue(r is DocumentReadResult.OcrNeeded)
        assertEquals("ocr_no_text_found", (r as DocumentReadResult.OcrNeeded).reason)
    }

    @Test fun `scanned pdf with no renderer degrades to ocr needed`() {
        val f = dir.newFile("norender.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte()))
        val r = OfflineDocumentReader(FakePdf(""), FakeOcr("x"), pdfRenderer = null).read(f)
        assertTrue(r is DocumentReadResult.OcrNeeded)
        assertEquals("pdf_ocr_renderer_unavailable", (r as DocumentReadResult.OcrNeeded).reason)
    }

    @Test fun `image is ocr-d when an engine is supplied`() {
        val f = dir.newFile("photo.png")
        // A real 1x1 PNG so BitmapFactory has something valid to decode
        val bmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val r = OfflineDocumentReader(ocr = FakeOcr("image ocr text")).read(f)
        assertTrue("expected OCR text, got $r", r is DocumentReadResult.Text)
        assertEquals("image ocr text", (r as DocumentReadResult.Text).text)
    }

    @Test fun `image with no engine degrades to image ocr not yet built`() {
        val f = dir.newFile("photo2.png")
        f.writeBytes(byteArrayOf(0x89.toByte(), 0x50.toByte()))
        val r = OfflineDocumentReader().read(f)
        assertTrue(r is DocumentReadResult.OcrNeeded)
        assertEquals("image_ocr_not_yet_built", (r as DocumentReadResult.OcrNeeded).reason)
    }

    @Test fun `image where ocr finds nothing degrades to ocr no text found`() {
        val f = dir.newFile("photo3.png")
        val bmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val r = OfflineDocumentReader(ocr = FakeOcr("   ")).read(f)
        assertTrue(r is DocumentReadResult.OcrNeeded)
        assertEquals("ocr_no_text_found", (r as DocumentReadResult.OcrNeeded).reason)
    }

    @Test fun `a pdf with a real text layer never hits the ocr path`() {
        val f = dir.newFile("textlayer.pdf")
        f.writeBytes(byteArrayOf(0x25.toByte(), 0x50.toByte()))
        val ocr = FakeOcr("ocr text")
        val r = OfflineDocumentReader(FakePdf("real text layer"), ocr, FakeRenderer(pages = 1)).read(f)
        (r as DocumentReadResult.Text).let {
            assertEquals("real text layer", it.text)
            assertEquals(0, ocr.bitmapCalls)
            assertEquals(0, ocr.imageCalls)
        }
    }
}
