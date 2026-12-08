package com.lola.aigentic

import java.io.File
import java.security.MessageDigest

/**
 * Imported-GGUF store — Kotlin port of lola_gguf.ModelStore. Pure JVM
 * (no Android imports) so it is unit-testable off-device, including against
 * the real 638 MB TinyLlama artifact.
 *
 * Layout per model: <root>/<id>.gguf (the file) + <root>/<id>.json (the
 * provenance sidecar). Import validates the header FIRST (refusing unknown
 * versions and non-GGUF files), then streams the copy with a sha256 digest,
 * and refuses an identical duplicate.
 */
class ModelStore(private val root: File) {

    class StoreError(msg: String) : Exception(msg)

    data class StoredModel(
        val modelId: String,
        val filename: String,
        val path: String,
        val sha256: String,
        val version: Int,
        val architecture: String,
        val basename: String,
        val tensorCount: Long,
        val totalParams: Long?,
        val contextLength: Long?,
        val sizeBytes: Long,
        val issues: List<String>
    )

    private fun idPath(id: String) = File(root, "$id.gguf")
    private fun metaPath(id: String) = File(root, "$id.json")

    private fun validateId(id: String) {
        if (id.isEmpty() || id.contains('/') || id.contains('\\') || id == "." || id == "..")
            throw StoreError("invalid model id: \"$id\"")
    }

    private fun slugify(s: String): String {
        val b = buildString {
            for (c in s) append(if (c.isLetterOrDigit() || c == '-' || c == '_' || c == '.') c else '-')
        }
        return b.trim('-', '.')
    }

    /** Import [src] (a GGUF already on disk). [modelId] null => auto-derived.
     *  [onProgress] (optional) receives (phase, percent) with phase in
     *  validating | hashing | storing and percent 0..100 (percent -1 =
     *  indeterminate). It is invoked on the importing thread. */
    fun importModel(src: File, modelId: String? = null, filename: String? = null,
                    onProgress: ((String, Int) -> Unit)? = null,
                    onYield: (() -> Boolean)? = null): StoredModel {
        if (!src.isFile) throw StoreError("source GGUF not found: " + src.path)
        onProgress?.invoke("validating", 0)
        val model = Gguf.parseHeader(src)
        if (model.version !in Gguf.KNOWN_VERSIONS)
            throw StoreError("refusing to import unsupported GGUF version ${model.version}")

        var fid: String
        if (modelId != null) {
            validateId(modelId)
            fid = modelId
        } else {
            val parts = listOfNotNull(
                model.metadata["general.basename"] as? String,
                model.metadata["general.organization"] as? String,
                model.metadata["general.version"] as? String,
                model.metadata["general.architecture"] as? String
            ).map { it.trim().lowercase().replace(' ', '-') }
            val derived = slugify(parts.joinToString("-"))
            fid = if (derived.isNotEmpty()) derived else slugify(src.name.removeSuffix(".gguf").lowercase()).ifEmpty { "model" }
            if (idPath(fid).exists()) {
                fid = "$fid-${sha256File(src, maxBytes = 1024 * 1024).take(6)}"
            }
            validateId(fid)
        }

        val existing = get(fid)
        onProgress?.invoke("hashing", -1)
        val srcHash = sha256File(file = src, onProgress = { pc -> onProgress?.invoke("hashing", pc) }, onYield = { onYield?.invoke() == true })
        if (existing != null && existing.sha256 == srcHash)
            throw StoreError("identical model already imported as $fid")
        if (idPath(fid).exists() || metaPath(fid).exists())
            throw StoreError("model ID already exists; remove it explicitly before replacing")

        root.mkdirs()
        val tmp = File(root, "$fid.gguf.part")
        val total = src.length()
        onProgress?.invoke("storing", 0)
        val copiedDigest = MessageDigest.getInstance("SHA-256")
        try {
            src.inputStream().use { fin ->
                tmp.outputStream().use { fout ->
                    val buf = ByteArray(1024 * 1024)
                    var size = 0L
                    while (true) {
                        val n = fin.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        check(n.toLong() <= total-size) { "Model grew during import" }
                        fout.write(buf, 0, n)
                        copiedDigest.update(buf,0,n)
                        size += n
                        if (total > 0 && size % (4L * 1024 * 1024) == 0L) {
                            onProgress?.invoke("storing", (100L * size / total).toInt().coerceIn(0, 99))
                            onYield?.invoke()
                        }
                    }
                    fout.fd.sync()
                }
            }
            val copiedHash = copiedDigest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (tmp.length() != total || copiedHash != srcHash || idPath(fid).exists() || !tmp.renameTo(idPath(fid))) {
                throw StoreError("incomplete model copy, checksum mismatch or rename failed")
            }
        } finally { tmp.delete() }
        onProgress?.invoke("storing", 100)

        val record = StoredModel(
            modelId = fid,
            filename = filename ?: src.name,
            path = idPath(fid).absolutePath,
            sha256 = srcHash,
            version = model.version,
            architecture = model.architecture,
            basename = model.basename,
            tensorCount = model.tensorCount,
            totalParams = if (model.tensors.isEmpty()) null else model.totalParams,
            contextLength = model.contextLength,
            sizeBytes = src.length(),
            issues = model.issues
        )
        writeMeta(record, model.metadata)
        return record
    }

    private fun writeMeta(r: StoredModel, metadata: Map<String, Any?>) {
        fun jstr(v: Any?): String = when (v) {
            null -> "null"
            is Number, is Boolean -> v.toString()
            is String -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            is List<*> -> v.joinToString(",", "[", "]") { jstr(it) }
            else -> "\"" + v.toString().replace("\"", "\\\"") + "\""
        }
        val metaJson = metadata.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"$k\": " + jstr(v)
        }
        metaPath(r.modelId).writeText(
            """
            {
              "model_id": "${r.modelId}",
              "filename": "${r.filename.replace("\"", "\\\"")}",
              "sha256": "${r.sha256}",
              "version": ${r.version},
              "architecture": "${r.architecture}",
              "basename": "${r.basename}",
              "tensor_count": ${r.tensorCount},
              "total_params": ${r.totalParams?.toString() ?: "null"},
              "context_length": ${r.contextLength?.toString() ?: "null"},
              "size_bytes": ${r.sizeBytes},
              "issues": [${r.issues.joinToString(",", "\"", "\"")}],
              "metadata": $metaJson
            }
            """.trimIndent()
        )
    }

    fun listModels(): List<StoredModel> {
        val files = root.listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val j = f.readText()
                fun g(key: String): String? =
                    Regex("\"$key\"\\s*:\\s*\"?([^,}\\n]+)\"?").find(j)?.groupValues?.get(1)?.trim()?.trim('"')
                StoredModel(
                    modelId = g("model_id") ?: return@mapNotNull null,
                    filename = g("filename") ?: "",
                    path = g("path") ?: idPath(g("model_id")!!).absolutePath,
                    sha256 = g("sha256") ?: "",
                    version = g("version")?.toIntOrNull() ?: 0,
                    architecture = g("architecture") ?: "",
                    basename = g("basename") ?: "",
                    tensorCount = g("tensor_count")?.toLongOrNull() ?: 0,
                    totalParams = g("total_params")?.takeIf { it != "null" }?.toLongOrNull(),
                    contextLength = g("context_length")?.takeIf { it != "null" }?.toLongOrNull(),
                    sizeBytes = g("size_bytes")?.toLongOrNull() ?: 0L,
                    issues = emptyList()
                )
            }.getOrNull()
        }.sortedBy { it.modelId }
    }

    fun get(modelId: String): StoredModel? = listModels().firstOrNull { it.modelId == modelId }

    fun remove(modelId: String): Boolean {
        validateId(modelId)
        var removed = false
        idPath(modelId).let { if (it.exists()) { it.delete(); removed = true } }
        metaPath(modelId).let { if (it.exists()) { it.delete(); removed = true } }
        return removed
    }

    companion object {
        fun sha256File(file: File, maxBytes: Long = Long.MAX_VALUE,
                       onProgress: ((Int) -> Unit)? = null,
                       onYield: (() -> Unit)? = null): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val total = file.length()
            file.inputStream().use { f ->
                val buf = ByteArray(1024 * 1024)
                var remaining = maxBytes
                var read = 0L
                while (remaining > 0) {
                    val n = f.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                    read += n
                    remaining -= n
                    if (total > 0 && read % (4L * 1024 * 1024) == 0L) {
                        onProgress?.invoke((100L * read / total).toInt().coerceIn(0, 99))
                        onYield?.invoke()
                    }
                }
            }
            onProgress?.invoke(100)
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** Persist/restore the ACTIVE model (the one the envelope's local
         *  rungs bind to). Null = none active. Pure JVM; stored as the plain
         *  file <root>/.active (empty content when none). */
        fun loadActiveModelId(root: File): String? =
            File(root, ".active").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

        fun saveActiveModelId(root: File, modelId: String?) {
            root.mkdirs()
            if (modelId == null) File(root, ".active").delete()
            else File(root, ".active").writeText(modelId.trim())
        }
    }
}
