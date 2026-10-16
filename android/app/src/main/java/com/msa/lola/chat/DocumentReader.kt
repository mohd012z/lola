package com.msa.lola.chat

import java.io.File

/**
 * Offline document reading — the answer to "once the import folder is done,
 * how does the offline AI process to read / OCR documents?"
 *
 * DESIGN (LOCAL_ONLY-first):
 * - A document is imported by the user (SAF / shared-storage picker) and
 *   copied into the app-private `imports/` folder — no URI permissions leak,
 *   no network involved, works on airplane mode.
 * - [DocumentReader] turns an imported file into a READABLE TEXT FORM:
 *     - plain text / md / json / code  -> copied verbatim
 *     - PDF (text layer)               -> per-page text (pdfbox-android, on-device)
 *     - PDF (scanned, no text layer)   -> per-page OCR (pdfbox render + ML Kit)
 *     - image (png/jpg/webp/bmp)       -> OCR (ML Kit, on-device)
 *   When no [DocumentOcr] is supplied (or OCR finds no text) the reader degrades
 *   to `OcrNeeded` — honest, not a silent failure (P6/P8).
 * - The resulting text is passed to the LOCAL engine as context (attached
 *   below the user's message, truncated to a context budget) — so "offline
 *   AI reads the document" is exactly: import -> read text -> local model
 *   answers ABOUT it, with no network call and no prompt uploaded to the
 *   cloud.
 *
 * The reader's dispatch is pure JVM (File, no Android types on the interface)
 * so the gate + JVM unit tests exercise the real logic with fakes
 * (FakePdf / FakeOcr / FakeRenderer); the pdfbox + ML Kit implementations run
 * on-device.
 */
sealed interface DocumentReadResult {
    /** Readable text produced (possibly truncated). [totalChars] is the pre-truncation length. */
    data class Text(val text: String, val totalChars: Int, val truncated: Boolean) : DocumentReadResult
    /** The format needs OCR and no OCR result was available (no engine, or OCR found no text). */
    data class OcrNeeded(val reason: String) : DocumentReadResult
    /** Unreadable format or I/O error — surfaced, not swallowed (P8). */
    data class Unreadable(val reason: String) : DocumentReadResult
}

/**
 * Reads imported files into text. Deterministic, no model, no network.
 */
interface DocumentReader {
    fun read(file: File): DocumentReadResult
}

/**
 * Extension -> capability dispatch.
 */
object ImportFormats {
    const val TEXT_EXTENSIONS = ".txt .md .markdown .json .log .csv .kt .java .py .js .ts .c .cpp .h .xml .yaml .yml .toml .ini .html .css .sql .sh .gradle.kts"
    const val PDF = ".pdf"
    const val IMAGE_EXTENSIONS = ".png .jpg .jpeg .webp .bmp"

    fun isText(ext: String): Boolean = TEXT_EXTENSIONS.contains(ext)
    fun isPdf(ext: String): Boolean = ext == PDF
    fun isImage(ext: String): Boolean = IMAGE_EXTENSIONS.contains(ext)
}

/**
 * The built-in offline reader. [pdfText] (PDF text layer), [ocr] (scanned PDF +
 * images) and [pdfRenderer] (scanned-PDF page->bitmap) are all OPTIONAL seams:
 * when present they upgrade the corresponding `OcrNeeded` degradation into real
 * extracted text; when absent the reader reports the honest `OcrNeeded` reason
 * (exactly the pre-OCR behaviour, so #221's tests hold unchanged).
 */
class OfflineDocumentReader(
    private val pdfText: PdfDocumentText? = null,
    private val ocr: DocumentOcr? = null,
    private val pdfRenderer: PdfPageRenderer? = null,
) : DocumentReader {
    override fun read(file: File): DocumentReadResult {
        if (!file.exists()) return DocumentReadResult.Unreadable("file_missing")
        val ext = ".${file.extension.lowercase()}"
        return when {
            ImportFormats.isText(ext) -> readPlain(file)
            ImportFormats.isPdf(ext) -> readPdf(file)
            ImportFormats.isImage(ext) -> readImage(file)
            else -> DocumentReadResult.Unreadable("format_not_supported:$ext")
        }
    }

    private fun readPlain(file: File): DocumentReadResult = try {
        val text = file.readText()
        if (text.isBlank()) DocumentReadResult.Unreadable("empty_file")
        else DocumentReadResult.Text(text, text.length, truncated = false)
    } catch (_: Exception) {
        DocumentReadResult.Unreadable("read_error")
    }

    private fun readPdf(file: File): DocumentReadResult {
        val pdf = pdfText
        if (pdf != null) {
            try {
                val text = pdf.extractText(file)
                if (!text.isNullOrBlank()) {
                    return DocumentReadResult.Text(text, text.length, truncated = false)
                }
                // A PDF whose text layer is blank is almost certainly SCANNED
                // pages — fall through to on-device OCR below.
            } catch (_: Exception) {
                return DocumentReadResult.Unreadable("pdf_error")
            }
        }
        // No usable text layer (or no pdf reader at all).
        val engine = ocr
        if (engine == null) {
            return if (pdf == null) DocumentReadResult.OcrNeeded("pdf_reader_unavailable")
            else DocumentReadResult.OcrNeeded("pdf_no_text_layer_scan_ocr_next")
        }
        return readScannedPdf(file, engine)
    }

    private fun readScannedPdf(file: File, engine: DocumentOcr): DocumentReadResult {
        val renderer = pdfRenderer
            ?: return DocumentReadResult.OcrNeeded("pdf_ocr_renderer_unavailable")
        val pages = renderer.pageCount(file)
        if (pages <= 0) return DocumentReadResult.Unreadable("pdf_error")
        val cap = pages.coerceAtMost(MAX_OCR_PAGES)
        var anyText = ""
        for (i in 0 until cap) {
            val bmp = renderer.renderPage(file, i) ?: continue
            val out = try {
                engine.read(bmp, i + 1)
            } finally {
                bmp.recycle()
            }
            if (!out.isNullOrBlank()) {
                anyText += if (anyText.isBlank()) out else "\n$out"
                if (anyText.length >= DOCUMENT_CONTEXT_BUDGET_CHARS) break
            }
        }
        return if (anyText.isBlank()) DocumentReadResult.OcrNeeded("ocr_no_text_found")
        else DocumentReadResult.Text(anyText, anyText.length, truncated = false)
    }

    private fun readImage(file: File): DocumentReadResult {
        val engine = ocr
            ?: return DocumentReadResult.OcrNeeded("image_ocr_not_yet_built")
        val out = engine.read(file)
        return if (out.isNullOrBlank()) DocumentReadResult.OcrNeeded("ocr_no_text_found")
        else DocumentReadResult.Text(out, out.length, truncated = false)
    }

    private companion object {
        // Bound the scanned-PDF page count so a 100-page scan can't OCR-forever
        // on a slow device; the chat budget truncates the composed context anyway.
        const val MAX_OCR_PAGES = 20
    }
}

/**
 * On-device PDF text extraction (pdfbox-android). Kept behind a small seam so
 * the pure-JVM reader tests never load the PDF library, and the seam itself
 * is the unit the connected check exercises.
 */
interface PdfDocumentText {
    /** Per-page text of the PDF, concatenated; blank when no text layer. */
    fun extractText(file: File): String?
}

/** pdfbox-android implementation — runs fully offline on-device.
 * NOTE: the AAR repackages the classes under com.tom_roush.pdfbox (not
 * org.apache.pdfbox) — verified against the 2.0.27.0 AAR's classes.jar. */
class AndroidPdfDocumentText : PdfDocumentText {
    override fun extractText(file: File): String? =
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(file).use { doc ->
            com.tom_roush.pdfbox.text.PDFTextStripper().getText(doc)
        }
}

/**
 * Copies a picked file (SAF Uri or path) into the app's private imports
 * folder and returns the stored file. Deterministic naming:
 * `imports/<unixMillis>_<sanitisedName>` — no collisions, no external
 * permissions needed afterwards (the file lives under filesDir).
 */
object ImportFolder {
    fun importFile(src: File, destDir: File): File {
        if (!src.exists()) throw IllegalArgumentException("source missing: ${src.path}")
        destDir.mkdirs()
        val safe = src.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "imported" }
        val dest = File(destDir, "${System.currentTimeMillis()}_$safe")
        src.copyTo(dest, overwrite = true)
        return dest
    }
}

/** Truncation budget for document context fed to the local model. */
const val DOCUMENT_CONTEXT_BUDGET_CHARS = 12_000

/**
 * Composes the attachment into the model prompt: the user's question plus a
 * clearly-labeled document section, truncated to the budget with an explicit
 * ellipsis marker (the model must not think it saw the whole file when it
 * did not — P6 honesty at the data boundary).
 */
fun attachDocumentToPrompt(prompt: String, fileName: String, text: String): String {
    val full = text
    val clipped = if (full.length > DOCUMENT_CONTEXT_BUDGET_CHARS)
        full.take(DOCUMENT_CONTEXT_BUDGET_CHARS) else full
    val marker = if (full.length > DOCUMENT_CONTEXT_BUDGET_CHARS)
        "\n[... document truncated to first $DOCUMENT_CONTEXT_BUDGET_CHARS of ${full.length} chars ...]"
    else ""
    return prompt +
        "\n\n[Attached document: $fileName (offline read, on-device text extraction)]\n" +
        clipped + marker
}

/**
 * Reads a picked [android.net.Uri] into a File the [DocumentReader] can
 * consume: SAF "document" uris expose a stream (never a path), so this
 * resolves a direct path when the uri is a file:// uri, and otherwise copies
 * the stream into the app-private cache. The copy is LOCAL_ONLY — no network,
 * works on airplane mode.
 */
fun android.net.Uri.toLocalFile(context: android.content.Context): File {
    val scheme = scheme
    if (scheme == "file") return File(android.net.Uri.decode(path ?: ""))
    val out = File(context.cacheDir, "picked_${System.currentTimeMillis()}")
    out.outputStream().use { os ->
        context.contentResolver.openInputStream(this)?.use { it.copyTo(os) }
            ?: throw java.io.IOException("cannot open $this")
    }
    val name = queryDisplayName(context)
    return if (name.isNullOrBlank()) out else renameWithSuffix(out, name)
}

private fun android.net.Uri.queryDisplayName(context: android.content.Context): String? = try {
    val cursor = context.contentResolver.query(this,
        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
    cursor?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
} catch (_: Exception) {
    null
}

private fun renameWithSuffix(file: File, name: String): File {
    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "picked" }
    val target = File(file.parentFile, "${file.nameWithoutExtension}_$safe")
    return if (file.renameTo(target)) target else file
}

/** Extract the file name from a picked uri (display name -> last path segment). */
fun android.net.Uri.pickedName(context: android.content.Context): String =
    queryDisplayName(context) ?: lastPathSegment ?: "picked_file"
