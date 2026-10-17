package com.msa.lola.works

import android.net.Uri
import android.content.Context
import com.msa.lola.chat.DocumentReadResult
import com.msa.lola.chat.DocumentReader
import java.io.File

/**
 * Works — the document corpus (Anam: "how to import any document in folder?").
 *
 * The old LOLA Aigentic app's "Works" tab, rebuilt natively: pick a FOLDER in
 * Android's file manager (SAF OpenTree) and every readable document in it —
 * PDF (incl. scanned pages via on-device ML Kit OCR), images, txt/md/csv,
 * office docs — is read OFF-DEVICE into text and indexed. No network at any
 * point (LOCAL_ONLY, the documented offline capability).
 *
 * [importTree] is the whole corpus operation; it is pure enough to JVM-test
 * with a temp dir + a fake [DocumentReader] (the chat screen's corpus callback
 * feeds the same reads into prompt context).
 */
class DocumentWorks {

    data class WorkDoc(
        val name: String,
        val ok: Boolean,
        val detail: String,
        val chars: Int,
        val text: String,
    )

    data class Corpus(
        val docs: List<WorkDoc>,
        val readCount: Int,
        val skippedCount: Int,
        val totalChars: Int,
    ) {
        val summary: String
            // ${docs.size} — BRACES required: `$docs.size` would expand `$docs`
            // (the List's toString) + literal ".size", not the count.
            get() = "$readCount/${docs.size} documents read (${totalChars} chars) — offline, zero network" +
                (if (skippedCount > 0) "; $skippedCount skipped/unreadable" else "")
    }

    companion object {
        /** The extensions the corpus reads (everything else is skipped + counted). */
        val SUPPORTED = setOf(
            "pdf", "txt", "md", "markdown", "csv", "json", "html", "htm", "log",
            "png", "jpg", "jpeg", "webp", "bmp",
            "docx", "xlsx", "pptx",
        )

        /** Per-document prompt budget (same order of magnitude as chat attach). */
        const val MAX_DOC_CHARS = 60_000
    }

    /**
     * Read every supported file under [dir] (recursively). [reader] is the
     * off-device document reader (injection seam for JVM tests). Scanned
     * images / scanned-PDFs are read by the SAME reader's on-device ML Kit
     * OCR — a doc that comes back [DocumentReadResult.OcrNeeded] (the reader
     * could not extract text) is counted as skipped, never faked.
     */
    fun importTree(dir: File, reader: DocumentReader): Corpus {
        val files = dir.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in SUPPORTED }
            .sortedBy { it.name.lowercase() }
            .toList()
        val docs = files.map { f ->
            when (val r = reader.read(f)) {
                is DocumentReadResult.Text -> WorkDoc(
                    name = f.name,
                    ok = true,
                    detail = if (r.truncated) "truncated to ${MAX_DOC_CHARS} chars" else "read offline",
                    chars = r.text.length,
                    text = r.text,
                )
                is DocumentReadResult.OcrNeeded -> WorkDoc(
                    name = f.name,
                    ok = false,
                    detail = "needs OCR: ${r.reason}",
                    chars = 0,
                    text = "",
                )
                is DocumentReadResult.Unreadable -> WorkDoc(
                    name = f.name,
                    ok = false,
                    detail = r.reason,
                    chars = 0,
                    text = "",
                )
            }
        }
        val readCount = docs.count { it.ok }
        return Corpus(
            docs = docs,
            readCount = readCount,
            skippedCount = docs.size - readCount,
            totalChars = docs.sumOf { it.chars },
        )
    }

    /**
     * The corpus as prompt context for a Works question (analog of
     * attachDocumentToPrompt, but for the whole folder): each doc section is
     * truncated to the budget, and the total is capped so a big folder can't
     * blow the context window. Empty corpus -> empty string (no-op context).
     */
    fun promptContext(corpus: Corpus, maxTotal: Int = 120_000): String {
        if (corpus.readCount == 0) return ""
        val sb = StringBuilder()
        var used = 0
        for (d in corpus.docs) {
            if (!d.ok) continue
            val section = "=== ${d.name} (${d.chars} chars) ===\n${d.text}\n\n"
            val take = section.length.coerceAtMost(maxTotal - used)
            if (take <= 0) break
            sb.append(section, 0, take)
            used += take
        }
        return sb.toString().trim()
    }

    /**
     * Copy a SAF tree uri into a local dir the reader can walk. SAF content
     * uris are not plain File paths; this walks the document tree and copies
     * each supported file into [dest]. Returns the number of files copied.
     */
    fun copyTreeToDir(context: Context, treeUri: Uri, dest: File): Int {
        dest.mkdirs()
        var count = 0
        val resolver = context.contentResolver
        fun walk(uri: Uri, into: File) {
            resolver.query(uri, null, null, null)?.use { c ->
                val idCol = c.getColumnIndexOrNull("document_id") ?: return@use
                val nameCol = c.getColumnIndexOrNull("display_name")
                val dirCol = c.getColumnIndexOrNull("is_directory")
                while (c.moveToNext()) {
                    val name = if (nameCol != null) c.getString(nameCol) ?: "file_${count + 1}" else "file_${count + 1}"
                    val isDir = dirCol != null && c.getInt(dirCol) == 1
                    val childUri = Uri.withAppendedPath(uri, c.getString(idCol))
                    if (isDir) {
                        walk(childUri, File(into, name).apply { mkdirs() })
                    } else if (name.substringAfterLast('.', "").lowercase() in SUPPORTED) {
                        val out = File(into, name)
                        resolver.openInputStream(childUri)?.use { input ->
                            out.outputStream().use { output -> input.copyTo(output) }
                        }
                        count++
                    }
                }
            }
        }
        walk(treeUri, dest)
        return count
    }

    private fun android.database.Cursor.getColumnIndexOrNull(col: String): Int? {
        val i = getColumnIndex(col)
        return if (i >= 0) i else null
    }
}
