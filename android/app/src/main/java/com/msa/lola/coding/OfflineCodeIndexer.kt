package com.msa.lola.coding

import java.io.File
import java.security.MessageDigest

/** Read-only, bounded offline source-code index for an app-private workspace copy.
 * No network, shell, execution, mutation, or arbitrary filesystem traversal.
 * A SAF folder must first be imported into an app-private workspace by the Android UI.
 */
data class CodeSource(
    val path: String,
    val language: String,
    val sha256: String,
    val lineCount: Int,
    val bytes: Long,
)

data class CodeHit(val path: String, val line: Int, val excerpt: String)

data class CodeIndex(val files: List<CodeSource>, val hits: List<CodeHit>, val skipped: Int)

class OfflineCodeIndexer(
    private val maxFiles: Int = 2_000,
    private val maxFileBytes: Long = 1_000_000L,
    private val maxTotalBytes: Long = 32_000_000L,
    private val maxHits: Int = 100,
) {
    init {
        require(maxFiles > 0 && maxFileBytes > 0 && maxTotalBytes > 0 && maxHits > 0)
    }

    private val extensions = mapOf(
        "kt" to "Kotlin", "kts" to "Kotlin", "java" to "Java",
        "py" to "Python", "js" to "JavaScript", "ts" to "TypeScript",
        "tsx" to "TypeScript", "jsx" to "JavaScript",
        "c" to "C", "h" to "C/C++", "cpp" to "C++", "hpp" to "C++",
        "rs" to "Rust", "go" to "Go", "swift" to "Swift",
        "html" to "HTML", "css" to "CSS", "json" to "JSON",
        "xml" to "XML", "yaml" to "YAML", "yml" to "YAML",
        "toml" to "TOML", "md" to "Markdown", "sql" to "SQL",
        "sh" to "Shell", "gradle" to "Gradle",
    )
    private val excluded = setOf(
        ".git", ".gradle", "node_modules", "build", "dist",
        ".idea", ".venv", "venv", "__pycache__", ".next",
    )
    private val secretNames = setOf(
        ".env", ".env.local", ".env.production", "id_rsa",
        "id_ed25519", "local.properties", "google-services.json",
        "secrets.properties", "credentials.json",
    )

    fun scan(root: File, query: String = ""): CodeIndex {
        require(root.isDirectory && !java.nio.file.Files.isSymbolicLink(root.toPath())) {
            "Workspace must be a real directory"
        }
        val rootPath = root.canonicalFile.toPath()
        val sources = mutableListOf<CodeSource>()
        val hits = mutableListOf<CodeHit>()
        var skipped = 0
        var total = 0L
        val pending = ArrayDeque<File>()
        pending.add(root)
        val needle = query.trim()
        while (pending.isNotEmpty()) {
            val file = pending.removeFirst()
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
                skipped++
                continue
            }
            if (!file.canonicalFile.toPath().startsWith(rootPath)) {
                skipped++
                continue
            }
            if (file.isDirectory) {
                if (file != root && (file.name in excluded || file.name.startsWith("."))) {
                    skipped++
                    continue
                }
                val children = file.listFiles()?.sortedBy { it.name } ?: emptyList()
                for (child in children) pending.add(child)
                continue
            }
            if (!file.isFile) continue
            val ext = file.extension.lowercase()
            val language = extensions[ext]
            if (language == null || file.name.lowercase() in secretNames ||
                file.name.endsWith(".min.js") || file.length() > maxFileBytes ||
                sources.size >= maxFiles || total + file.length() > maxTotalBytes) {
                skipped++
                continue
            }
            val bytes = try { file.readBytes() } catch (_: Exception) {
                skipped++
                continue
            }
            if (bytes.any { it == 0.toByte() }) {
                skipped++
                continue
            }
            val text = bytes.toString(Charsets.UTF_8)
            if ('\uFFFD' in text) {
                skipped++
                continue
            }
            val relative = rootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
            val lines = text.split('\n')
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            sources.add(CodeSource(relative, language, hash, lines.size, bytes.size.toLong()))
            total += bytes.size
            if (needle.isNotEmpty() && hits.size < maxHits) {
                for ((i, line) in lines.withIndex()) {
                    if (line.contains(needle, ignoreCase = true)) {
                        hits.add(CodeHit(relative, i + 1, line.take(240)))
                        if (hits.size == maxHits) break
                    }
                }
            }
        }
        return CodeIndex(sources, hits, skipped)
    }
}
