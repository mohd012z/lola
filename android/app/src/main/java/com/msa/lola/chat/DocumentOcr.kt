package com.msa.lola.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * On-device OCR — the answer to "how does the offline AI READ SCANNED
 * documents?" (continuation of #221's offline document slice, where scanned
 * images / scanned-PDF pages reported `OcrNeeded` as the next slice).
 *
 * DESIGN (LOCAL_ONLY-first):
 * - [DocumentOcr] is the pure seam: turn a scanned image [File] (or a rendered
 *   PDF page [Bitmap]) into its text, or null when there is no readable text.
 *   Null is NOT an error — it is the honest "nothing to read" that
 *   [OfflineDocumentReader] maps back to `OcrNeeded`. The seam is JVM-typed
 *   (File/Bitmap, no Context) so the reader's dispatch logic stays unit-testable
 *   with a fake, exactly like the [PdfDocumentText] seam.
 * - [AndroidMlKitDocumentOcr] is the on-device implementation: Google ML Kit
 *   text recognition via the BUNDLED variant (`com.google.mlkit:text-
 *   recognition`) — the OCR model ships inside the APK assets, so recognition
 *   runs fully offline on the device: no network, no Google Play services,
 *   works on airplane mode.
 * - OCR is CPU-heavy and BLOCKING (`Tasks.await`): it must be invoked off the
 *   main thread. The chat read path already runs on Dispatchers.Default
 *   (#222 P0-1), and a per-page await timeout bounds the worst case — a timeout
 *   degrades to `OcrNeeded("ocr_timeout")`, never a crash and never an ANR.
 *
 * The ML Kit API surface used here was verified against the real AARs
 * (the resolved 19.0.0 text API: `TextRecognition.getClient(
 * TextRecognizerOptionsInterface)` -> `TextRecognizer.process(InputImage)` ->
 * `Task<Text>`; `Text.getTextBlocks()` -> `getLines()` -> `getText()`;
 * `TextRecognizer.close()`; `InputImage.fromBitmap(bitmap, 0)`;
 * `Tasks.await(Task, timeout, unit)`).
 */
interface DocumentOcr {
    /**
     * Text of a scanned image [file] (png/jpg/jpeg/webp/bmp), or null when
     * there is no readable text / the image cannot be decoded.
     */
    fun read(file: File): String?
    /**
     * Text of a scanned [bitmap] (a rendered PDF page), or null when there is
     * no readable text. [page] is a 1-based label the caller may use to
     * separate pages in the composed output.
     */
    fun read(bitmap: Bitmap, page: Int): String?

    /** Convenience for single-image callers. */
    fun read(bitmap: Bitmap): String? = read(bitmap, 1)
}

/**
 * Renders the pages of a scanned PDF into bitmaps for OCR. Kept behind a seam
 * (like [DocumentOcr]/[PdfDocumentText]) so the reader's scanned-PDF branch is
 * unit-testable on the JVM without loading pdfbox rendering; the real
 * implementation (pdfbox-android `PDFRenderer`) runs on-device.
 */
interface PdfPageRenderer {
    /** Page count of the PDF, or 0 when it cannot be opened. */
    fun pageCount(file: File): Int
    /**
     * Renders page [pageIndex] (0-based). Returns the bitmap the caller must
     * `recycle()` after OCR, or null when the page cannot be rendered.
     */
    fun renderPage(file: File, pageIndex: Int): Bitmap?
}

/** pdfbox-android implementation — runs fully offline on-device. */
class AndroidPdfPageRenderer : PdfPageRenderer {
    override fun pageCount(file: File): Int = try {
        PDDocument.load(file).use { it.getNumberOfPages() }
    } catch (_: Exception) {
        0
    }

    override fun renderPage(file: File, pageIndex: Int): Bitmap? = try {
        PDDocument.load(file).use { doc ->
            PDFRenderer(doc).renderImage(pageIndex, RENDER_SCALE)
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        // 200 px/inch is the standard OCR digitization target; higher just
        // burns CPU and memory on-device with no accuracy gain for print text.
        const val RENDER_SCALE = 200f
    }
}

/**
 * ML Kit on-device OCR — fully offline (bundled model, no Play services).
 * Blocking: must run off the main thread (see [DocumentOcr] kdoc).
 */
class AndroidMlKitDocumentOcr : DocumentOcr {

    override fun read(file: File): String? {
        val bmp = try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (_: Exception) {
            null
        }
        if (bmp == null) return null
        return try {
            read(bmp, 1)
        } finally {
            bmp.recycle()
        }
    }

    override fun read(bitmap: Bitmap, page: Int): String? {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val text = Tasks.await(recognizer.process(image), OCR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val sb = StringBuilder()
            for (block in text.getTextBlocks()) {
                for (line in block.getLines()) {
                    if (line.getText().isNotBlank()) sb.append(line.getText()).append('\n')
                }
            }
            val result = sb.toString().trim()
            if (result.isEmpty()) null else result
        } catch (_: java.util.concurrent.TimeoutException) {
            null // caller maps to ocr_timeout
        } catch (_: Exception) {
            null // corrupt image / model not ready -> honest "no text", not a crash
        } finally {
            recognizer.close()
        }
    }

    private companion object {
        const val OCR_TIMEOUT_SECONDS = 60L
    }
}
