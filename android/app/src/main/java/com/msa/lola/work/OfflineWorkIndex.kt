package com.msa.lola.work

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Offline-only SAF text workspace. Never reads network or executes imported content. */
class OfflineWorkIndex(private val resolver: ContentResolver, private val root: File) {
    data class Result(val indexed: Int, val skipped: Int, val bytes: Long)
    private val allowed = setOf("txt", "md", "markdown", "csv", "json", "xml", "kt", "java",
        "py", "js", "ts", "tsx", "jsx", "html", "css", "gradle", "properties", "yml", "yaml", "log")
    private val maxFiles = 500
    private val maxFileBytes = 1024L * 1024L
    private val maxTotalBytes = 16L * 1024L * 1024L

    @Synchronized fun importTree(tree: Uri): Result {
        require(DocumentsContract.isTreeUri(tree)) { "Select a folder using Android's folder picker" }
        require(root.exists() || root.mkdirs()) { "Cannot create index directory" }
        // Recover a previously interrupted activation before writing anything new.
        val activeAtStart = File(root, "index")
        val backupAtStart = File(root, "index-old")
        if (!activeAtStart.exists() && backupAtStart.exists()) {
            check(backupAtStart.renameTo(activeAtStart)) { "Cannot restore last known-good index" }
        }
        val stage = File(root, "index-next")
        if (stage.exists()) require(stage.deleteRecursively()) { "Cannot clean staging directory" }
        require(stage.mkdirs()) { "Cannot create staging directory" }
        var indexed = 0
        var skipped = 0
        var total = 0L
        val queue = ArrayDeque<Pair<Uri, Int>>()
        queue.add(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)) to 0)
        val seen = HashSet<String>()
        var visited = 0
        val maxVisited = 10_000
        try {
            while (queue.isNotEmpty() && indexed < maxFiles && visited < maxVisited) {
                val (dir, depth) = queue.removeFirst()
                if (depth > 12 || !seen.add(dir.toString())) continue
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
                resolver.query(children, arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                ), null, null, null)?.use { cursor ->
                    while (cursor.moveToNext() && indexed < maxFiles && visited++ < maxVisited) {
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: continue
                        val size = if (cursor.isNull(3)) -1L else cursor.getLong(3)
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < 12) queue.add(uri to (depth + 1))
                            continue
                        }
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext !in allowed || size > maxFileBytes || total >= maxTotalBytes) {
                            skipped++
                            continue
                        }
                        val remaining = minOf(maxFileBytes, maxTotalBytes - total)
                        val data = try {
                            resolver.openInputStream(uri)?.use { input ->
                                readBounded(input, remaining.toInt())
                            }
                        } catch (_: Exception) { null }
                        if (data == null || data.any { it == 0.toByte() }) { skipped++; continue }
                        val text = try {
                            StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(data)).toString()
                        } catch (_: Exception) { skipped++; continue }
                        val target = File(stage, "%05d.txt".format(indexed))
                        target.writeText("SOURCE: " + name.replace('\n', ' ') + "\n" + text)
                        indexed++
                        total += data.size
                    }
                }
            }
            val active = File(root, "index")
            val old = File(root, "index-old")
            // Never discard a backup until the active index has been replaced.
            if (old.exists() && !old.deleteRecursively()) error("Cannot clean previous backup")
            val hadActive = active.exists()
            if (hadActive && !active.renameTo(old)) error("Cannot stage previous index")
            if (!stage.renameTo(active)) {
                if (hadActive) check(old.renameTo(active)) {
                    "Activation and rollback failed; last known-good index is in index-old"
                }
                error("Cannot activate new index")
            }
            // Successful activation: stale backup cleanup is best-effort.
            if (old.exists()) old.deleteRecursively()
            return Result(indexed, skipped, total)
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    // Avoid InputStream.readNBytes, which is unavailable on older Android APIs.
    private fun readBounded(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size() + 1))
            if (n < 0) return out.toByteArray()
            if (n == 0 || n > limit - out.size()) return null
            out.write(buffer, 0, n)
        }
    }

    @Synchronized fun search(query: String, limit: Int = 8): List<String> {
        val term = query.trim()
        if (term.length < 2) return emptyList()
        return File(root, "index").listFiles()?.asSequence()
            ?.filter { it.isFile && it.extension == "txt" }
            ?.sortedBy { it.name }
            ?.mapNotNull { file ->
                val text = file.readText()
                val at = text.indexOf(term, ignoreCase = true)
                if (at < 0) null else text.substringBefore('\n') + "\n" + text.substring(maxOf(0, at - 120), minOf(text.length, at + 360))
            }?.take(limit.coerceIn(1, 20))?.toList() ?: emptyList()
    }
}
