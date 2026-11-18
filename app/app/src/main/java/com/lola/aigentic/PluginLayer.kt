package com.lola.aigentic

import java.io.File
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/**
 * Plugin layer v2 — user-configured capabilities, all persisted as files so
 * the JVM core is pure (unit-testable off-device):
 *
 *  - [ProviderStore]: OpenAI-compatible chat providers (base URL + API key +
 *    model name). The key is written to a 0600 file; [Provider.redacted]
 *    (the form sent to JS) REDACTS it. L7-external chat runs only through an
 *    explicitly enabled provider — no silent network calls.
 *  - [ChatClient]: minimal OpenAI /v1/chat/completions call (blocking;
 *    intended to be invoked on a worker thread). Failures are typed,
 *    never swallowed.
 *  - [WorksStore]: file workspaces (the "Works" tab) — named sets of
 *    file COPIES in app storage, plus FOLDER REFERENCES (SAF tree URI,
 *    listed and read on demand — never copied).
 *  - [ChatSessions]: multi-session conversation history with recall.
 *
 * Honesty contract: nothing here fabricates model output. If no provider
 * is enabled, the UI says so and falls back to a labeled L0 status reply.
 */

/**
 * Replace a small app-private metadata file with a fully staged version.
 * Atomic rename prevents readers seeing partially written JSON on Android's
 * local filesystem. fsync covers staging bytes; directory durability after
 * sudden power loss is still a distinct Android/database concern.
 */
internal object AtomicLocalText {
    fun write(target: File, content: String) {
        val parent = target.parentFile
            ?: throw java.io.IOException("metadata target has no parent")
        if (!parent.isDirectory) throw java.io.IOException("metadata directory missing")
        val staged = File.createTempFile(".lola-meta-", ".tmp", parent)
        try {
            java.io.FileOutputStream(staged).use { output ->
                output.write(content.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!staged.renameTo(target))
                throw java.io.IOException("could not replace metadata atomically")
        } finally {
            staged.delete()
        }
    }
}

/** JSON string escaping (backslashes first — order matters). */
internal object J {
    fun esc(s: String): String = buildString(s.length) {
        for (ch in s) when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) {
                append("\\u")
                append(ch.code.toString(16).padStart(4, '0'))
            } else append(ch)
        }
    }
}

/** Decode escaped JSON string contents for provider, workspace, and session files. */
internal fun unescJson(s: String): String = ChatCompletionJson.decodeStringBody(s)

// --------------------------------------------------------------------------
// Providers
// --------------------------------------------------------------------------

data class Provider(
    val id: String,
    var name: String,
    var baseUrl: String,
    var apiKey: String,
    var model: String,
    var enabled: Boolean,
    var format: String = "openai"   // "openai" | "github" (Copilot API) | "huggingface" (Inference Providers)
) {
    fun redacted(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "base_url" to baseUrl,
        "api_key" to (if (apiKey.isBlank()) "" else "•••" + apiKey.takeLast(4)),
        "model" to model,
        "enabled" to enabled,
        "format" to (if (format.isBlank()) "openai" else format)
    )
}

class ProviderStore(private val dir: File) {
    class ProviderError(msg: String) : Exception(msg)

    private fun file(id: String) = File(dir, "$id.json")

    private fun validateId(id: String) {
        if (id.isEmpty() || id.contains('/') || id.contains('\\') || id == "." || id == ".." ||
            !id.matches(Regex("[a-zA-Z0-9_-]{1,64}"))
        ) throw ProviderError("invalid provider id: \"$id\"")
    }

    fun save(p: Provider): Provider {
        dir.mkdirs()
        validateId(p.id)
        require(p.baseUrl.isNotBlank()) { "base_url required" }
        require(p.model.isNotBlank()) { "model required" }
        val norm = p.copy(baseUrl = p.baseUrl.trimEnd('/').ifBlank { p.baseUrl })
        val target = file(p.id)
        val staged = File.createTempFile("provider-", ".tmp", dir)
        try {
            // Restrict the staging file BEFORE writing any credential bytes.
            // A failed write must not truncate the previous provider config.
            if (!staged.setReadable(false, false) ||
                !staged.setWritable(false, false) ||
                !staged.setReadable(true, true) ||
                !staged.setWritable(true, true))
                throw ProviderError("cannot secure provider file")
            val json = """
            {
              "id": "${J.esc(norm.id)}",
              "name": "${J.esc(norm.name)}",
              "base_url": "${J.esc(norm.baseUrl)}",
              "api_key": "${J.esc(norm.apiKey)}",
              "model": "${J.esc(norm.model)}",
              "enabled": ${norm.enabled},
              "format": "${J.esc(if (norm.format.isBlank()) "openai" else norm.format)}"
            }
            """.trimIndent()
            staged.writeText(json)
            // Android app-private storage is on a local filesystem. renameTo
            // replaces the target on Android/Linux; if that fails, preserve
            // the original and report the error instead of deleting it.
            if (!staged.renameTo(target))
                throw ProviderError("could not commit provider settings")
        } finally {
            staged.delete()
        }
        return p
    }

    fun remove(id: String): Boolean {
        validateId(id)
        return file(id).delete()
    }

    fun list(): List<Provider> {
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val j = f.readText()
                fun g(key: String, default: String = ""): String =
                    Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(j)
                        ?.groupValues?.get(1)?.let { unescJson(it) } ?: default
                fun b(key: String): Boolean =
                    Regex("\"$key\"\\s*:\\s*(true|false)").find(j)?.groupValues?.get(1) == "true"
                Provider(g("id", f.name.removeSuffix(".json")), g("name", g("id")),
                    g("base_url"), g("api_key"), g("model"), b("enabled"), g("format", "openai").ifBlank { "openai" })
            }.getOrNull()
        }.sortedBy { it.id }
    }

    fun get(id: String): Provider? = list().firstOrNull { it.id == id }

    val active: Provider?
        get() = list().firstOrNull { it.enabled }
}

// --------------------------------------------------------------------------
// Chat client (OpenAI-compatible)
// --------------------------------------------------------------------------

data class ChatMessage(val role: String, val content: String)


open class ChatClient {
    class ChatError(msg: String) : Exception(msg)

    /** Endpoint path for the provider's API format (JVM-testable).
     *  "github" = GitHub Copilot API (Authorization: Bearer <Copilot access
     *  token>). Everything else (OpenAI, Ollama, llama.cpp) = /v1 path. */
    open fun endpointPath(p: Provider): String = when (p.format) {
        "github" -> "/chat/completions"
        "huggingface" -> "/v1/chat/completions"
        else -> "/v1/chat/completions"
    }

    /**
     * Validate the destination BEFORE opening a socket or attaching credentials.
     * HTTPS is mandatory for public endpoints. Plain HTTP is restricted to
     * literal private-network IPs or localhost, and NEVER carries a bearer key.
     *
     * Accept both base host URLs and already versioned /v1 base URLs.
     * No DNS lookup is performed during transport-policy evaluation.
     */
    open fun endpointUrl(p: Provider): URL {
        val raw = p.baseUrl.trim().trimEnd('/')
        val uri = try { URI(raw) } catch (_: Exception) {
            throw ChatError("invalid provider base URL")
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: throw ChatError("provider base URL requires a hostname")
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null)
            throw ChatError("provider base URL cannot contain credentials, query or fragment")
        if (scheme != "https" && scheme != "http")
            throw ChatError("provider URL must use http or https")
        if (scheme == "http") {
            val ipv4 = host.split('.').map { it.toIntOrNull() }
            val validIpv4 = ipv4.size == 4 && ipv4.all { it != null && it in 0..255 }
            val privateIpv4 = validIpv4 && (
                ipv4[0] == 10 || ipv4[0] == 127 ||
                (ipv4[0] == 192 && ipv4[1] == 168) ||
                (ipv4[0] == 172 && ipv4[1] in 16..31) ||
                (ipv4[0] == 169 && ipv4[1] == 254)
            )
            val privateHost = host == "localhost" || host.trim('[', ']') == "::1" || privateIpv4
            if (!privateHost) throw ChatError("unencrypted remote provider URL rejected")
            if (p.apiKey.isNotBlank())
                throw ChatError("HTTPS required when provider uses an API key")
        }
        val endpoint = endpointPath(p)
        val suffix = if (raw.endsWith("/v1") && endpoint.startsWith("/v1/"))
            endpoint.removePrefix("/v1") else endpoint
        return URI(raw + suffix).toURL()
    }

    /**
     * Only standard chat roles belong in an OpenAI-compatible messages array.
     * Internal agent/tool audit entries are stored locally but are not valid
     * wire messages without tool_call_id metadata.
     */
    internal fun wireMessages(messages: List<ChatMessage>): List<ChatMessage> {
        // Reserve the first slot for the trusted system policy even when the
        // conversation exceeds the API context window. Ignore later system
        // records and local-only agent/tool audit entries.
        val system = messages.firstOrNull()?.takeIf { it.role == "system" }
        val context = messages.drop(if (system == null) 0 else 1)
            .filter { ChatHistoryPrivacy.maySend(it.role, it.content) }
        return if (system == null) context.takeLast(32)
            else listOf(system) + context.takeLast(31)
    }

    private fun boundedResponse(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count == -1) break
            if (count == 0) continue
            if (count > ChatCompletionJson.MAX_RESPONSE_BYTES - out.size())
                throw ChatError("provider response exceeded size limit")
            out.write(buffer, 0, count)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** Blocking call; destination is validated before request creation. */
    open fun complete(p: Provider, messages: List<ChatMessage>): String {
        val url = endpointUrl(p)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            // Do not forward bearer credentials or prompts to redirected hosts.
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 120_000
            setRequestProperty("Content-Type", "application/json")
            if (p.apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer ${p.apiKey}")
            if (p.format == "github") {
                setRequestProperty("User-Agent", "lola-aigentic")
                setRequestProperty("Editor-Version", "lola-aigentic")
                setRequestProperty("Copilot-Integration-Id", "lola-aigentic")
            } else if (p.format == "huggingface") {
                setRequestProperty("User-Agent", "lola-aigentic")
            }
            doOutput = true
        }
        val body = buildString {
            append("{\"model\":\"")
            append(J.esc(p.model))
            append("\",\"messages\":[")
            wireMessages(messages).forEachIndexed { i, m ->
                if (i > 0) append(",")
                append("{\"role\":\"")
                append(J.esc(m.role.ifBlank { "user" }))
                append("\",\"content\":\"")
                append(J.esc(m.content))
                append("\"}")
            }
            append("]}")
        }
        val resp: String
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299)
                throw ChatError("HTTP $code (provider request failed)")
            resp = conn.inputStream.use { boundedResponse(it) }
        } catch (e: ChatError) {
            throw e
        } catch (e: Exception) {
            throw ChatError("request failed (${e.javaClass.simpleName})")
        } finally {
            conn.disconnect()
        }
        return try {
            ChatCompletionJson.extract(resp)
        } catch (_: IllegalArgumentException) {
            throw ChatError("invalid provider response")
        }
    }
}

// --------------------------------------------------------------------------
// Works (file workspaces: copies + folder references)
// --------------------------------------------------------------------------

data class WorkFile(
    val workId: String,
    val fileId: String,
    val filename: String,
    val sizeBytes: Long,
    val path: String
)

/**
 * A FOLDER reference in a work: the SAF document-tree URI is persisted
 * (read permission granted by the user in the picker). Files INSIDE the
 * folder are NOT copied — they are listed and read on demand (the LLM/agent
 * decides what to read). [uri] is opaque to the JVM layer.
 */
data class WorkFolder(
    val workId: String,
    val folderId: String,
    val name: String,
    val uri: String
)

class WorksStore(private val root: File) {
    class WorksError(msg: String) : Exception(msg)

    private fun workDir(id: String) = File(root, id)

    private fun validateId(id: String) {
        if (id.isEmpty() || id.contains('/') || id.contains('\\') || id == "." || id == ".." ||
            !id.matches(Regex("[a-zA-Z0-9_-]{1,64}"))
        ) throw WorksError("invalid work id: \"$id\"")
    }

    fun createWork(name: String): String {
        root.mkdirs()
        val slug = name.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').ifEmpty { "work" }.take(28)
        var id = slug
        var i = 2
        while (workDir(id).exists()) { id = "$slug-$i"; i++ }
        workDir(id).mkdirs()
        AtomicLocalText.write(meta(id), name.trim().ifEmpty { id })
        return id
    }

    private fun validateFileId(fileId: String) {
        // Only generated file-copy IDs are deletable. The old check permitted
        // names such as "meta.txt" or "folders.json" to delete Work metadata.
        if (!fileId.matches(Regex("f[a-z0-9]{2,64}")))
            throw WorksError("invalid work file id")
    }

    /**
     * Delete incomplete/stale Work import artifacts from a previous crash.
     * Call at Activity startup, before starting the next import. A 24-hour
     * minimum age avoids erasing a legitimate ongoing SAF copy even when
     * another Activity instance remains alive in the same process.
     *
     * Never touch committed file IDs, their name sidecars or folder metadata.
     * An orphan .name is removed only if its matching data file is absent.
     */
    fun recoverInterruptedImports(
        minAgeMillis: Long = 86_400_000L,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        require(minAgeMillis >= 0L) { "minimum import recovery age must not be negative" }
        val cutoff = nowMillis - minAgeMillis
        var cleaned = 0
        root.listFiles { f -> f.isDirectory }?.forEach { wd ->
            wd.listFiles { f -> f.isFile }?.forEach { candidate ->
                val name = candidate.name
                val partId = Regex("^\\.(f[a-z0-9]{2,64})\\.part$").matchEntire(name)?.groupValues?.get(1)
                val labelId = Regex("^(f[a-z0-9]{2,64})\\.name$").matchEntire(name)?.groupValues?.get(1)
                val stale = candidate.lastModified() > 0L && candidate.lastModified() <= cutoff
                val orphanLabel = labelId != null && !File(wd, labelId).exists()
                if (stale && (partId != null || orphanLabel) && candidate.delete()) cleaned++
            }
        }
        return cleaned
    }

    /**
     * Import directly from a SAF/file stream; do not buffer the entire input
     * in RAM or create a second copy in Android's cache directory.
     * A hidden staging file prevents partially copied content appearing in
     * the Work list. Any error removes the staging file and name sidecar.
     */
    fun addStreamFile(workId: String, input: java.io.InputStream, filename: String): WorkFile {
        validateId(workId)
        val wd = workDir(workId)
        if (!wd.isDirectory) throw WorksError("unknown work: $workId")
        val fileId = "f" + java.util.UUID.randomUUID().toString().replace("-", "")
        val dest = File(wd, fileId)
        val partial = File(wd, ".$fileId.part")
        val displayFile = File(wd, "$fileId.name")
        val displayName = filename.trim().ifBlank { "document" }.take(255)
        try {
            var copied = 0L
            partial.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    // Maintain breathing room for the app's database, logs and
                    // OS. Check during copy; SAF providers may report unknown
                    // lengths and usable space changes during an import.
                    val free = wd.usableSpace
                    if (free > 0 && free < count.toLong() + 1_048_576L)
                        throw WorksError("insufficient free storage to import document")
                    output.write(buffer, 0, count)
                    copied += count
                }
            }
            // Persist the file label before making the data file visible.
            displayFile.writeText(displayName)
            if (!partial.renameTo(dest)) throw WorksError("could not commit imported document")
            return WorkFile(workId, fileId, displayName, copied, dest.absolutePath)
        } catch (e: Exception) {
            partial.delete()
            displayFile.delete()
            dest.delete()
            throw e
        }
    }

    fun addFile(workId: String, src: File, filename: String): WorkFile {
        if (!src.isFile) throw WorksError("file not found: " + src.path)
        return src.inputStream().use { addStreamFile(workId, it, filename.ifBlank { src.name }) }
    }

    fun removeFile(workId: String, fileId: String): Boolean {
        validateId(workId)
        validateFileId(fileId)
        val wd = workDir(workId)
        val removed = File(wd, fileId).delete()
        if (removed) File(wd, "$fileId.name").delete()
        return removed
    }

    fun files(workId: String): List<WorkFile> {
        validateId(workId)
        val wd = workDir(workId)
        val candidates = wd.listFiles { f ->
            f.isFile && f.name.matches(Regex("f[a-z0-9]{2,64}"))
        } ?: return emptyList()
        return candidates.map { stored ->
            val name = File(wd, "${stored.name}.name").takeIf { it.isFile }
                ?.let { runCatching { it.readText().trim() }.getOrNull() }
                ?.takeIf { it.isNotBlank() } ?: stored.name
            WorkFile(workId, stored.name, name, stored.length(), stored.absolutePath)
        }.sortedBy { it.path }
    }

    private fun meta(id: String) = File(workDir(id), "meta.txt")
    private fun foldersFile(id: String) = File(workDir(id), "folders.json")

    private fun writeFolders(workId: String, list: List<WorkFolder>) {
        AtomicLocalText.write(foldersFile(workId),
            list.joinToString(",", "[", "]") {
                "{\"folder_id\": \"${J.esc(it.folderId)}\", \"name\": \"${J.esc(it.name)}\", \"uri\": \"${J.esc(it.uri)}\"}"
            }
        )
    }

    fun folders(workId: String): List<WorkFolder> {
        validateId(workId)
        val f = foldersFile(workId)
        if (!f.isFile) return emptyList()
        // Split-on-'}' corrupts user-provided folder names/URIs containing
        // braces. Use the bounded structural JSON parser shared by the chat API.
        return try {
            val entries = ChatCompletionJson.parseValue(f.readText()) as? List<*>
                ?: return emptyList()
            entries.mapNotNull { entry ->
                val obj = entry as? Map<*, *> ?: return@mapNotNull null
                val fid = obj["folder_id"] as? String ?: return@mapNotNull null
                if (!fid.matches(Regex("[a-z0-9_-]{1,64}"))) return@mapNotNull null
                val name = (obj["name"] as? String).orEmpty().ifBlank { fid }
                val uri = obj["uri"] as? String ?: return@mapNotNull null
                if (uri.isBlank()) return@mapNotNull null
                WorkFolder(workId, fid, name, uri)
            }
        } catch (_: Exception) { emptyList() }
    }

    fun addFolder(workId: String, name: String, uri: String): WorkFolder {
        validateId(workId)
        if (!workDir(workId).isDirectory) throw WorksError("unknown work: $workId")
        val existing = folders(workId)
        val slug = name.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').ifEmpty { "folder" }.take(24)
        var fid = slug
        var i = 2
        while (existing.any { it.folderId == fid }) { fid = "$slug-$i"; i++ }
        val wf = WorkFolder(workId, fid, name.trim().ifEmpty { slug }, uri)
        writeFolders(workId, existing + wf)
        return wf
    }

    fun removeFolder(workId: String, folderId: String): Boolean {
        validateId(workId)
        if (folderId.contains('/') || folderId.contains('\\')) throw WorksError("invalid folder id")
        val all = folders(workId)
        val remaining = all.filterNot { it.folderId == folderId }
        if (remaining.size == all.size) return false
        writeFolders(workId, remaining)
        return true
    }

    fun works(): List<Map<String, Any?>> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.map { d ->
            val f = files(d.name)
            mapOf(
                "id" to d.name,
                "name" to (meta(d.name).takeIf { it.isFile }?.readText()?.trim() ?: d.name),
                "files" to f,
                "folders" to folders(d.name),
                "total_bytes" to f.sumOf { it.sizeBytes }
            )
        }.sortedByDescending { it["id"].toString() }
    }

    fun removeWork(workId: String): Boolean {
        validateId(workId)
        val wd = workDir(workId)
        val files = wd.listFiles() ?: return false
        var ok = true
        files.forEach { ok = it.delete() && ok }
        ok = wd.delete() && ok
        return ok
    }
}

// --------------------------------------------------------------------------
// Chat sessions (history + recall)
// --------------------------------------------------------------------------

/**
 * Multi-session chat history. Each session is a directory:
 *   <dir>/<id>/meta.json  — {"id","title","work_id","created_at"}
 *   <dir>/<id>/log.txt    — lines of "role<tab>content"
 *                           (role: user|assistant|assistant_local|agent|tool)
 *
 * Deterministic ids (slug + counter suffix) so the same title twice never
 * collides; ids are the only identifiers (validated, no path tricks).
 */
class ChatSessions(private val dir: File) {
    class SessionsError(msg: String) : Exception(msg)

    data class Session(
        val id: String,
        val title: String,
        val workId: String?,
        val createdAt: Long,
        val providerId: String? = null   // per-session model binding; null = use the active provider
    )

    private fun validateId(id: String) {
        if (!id.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) throw SessionsError("invalid session id: \"$id\"")
    }
    private fun dirOf(id: String) = File(dir, id)
    private fun metaOf(id: String) = File(dirOf(id), "meta.json")
    private fun logOf(id: String) = File(dirOf(id), "log.txt")

    /** Strictly-monotonic created_at: never <= any existing session's value, so
     *  `list()`'s `sortedByDescending { createdAt }` stays deterministic even
     *  when two sessions are created within the same millisecond. */
    private fun nextCreatedAt(): Long {
        val now = System.currentTimeMillis()
        val maxExisting = this.list().maxOfOrNull { it.createdAt } ?: 0L
        return (maxExisting + 1).coerceAtLeast(now)
    }

    private fun writeMeta(id: String, title: String, workId: String?, createdAt: Long, providerId: String? = null) {
        val j = buildString {
            append("{")
            append("\"id\": \"").append(J.esc(id)).append("\", ")
            append("\"title\": \"").append(J.esc(title)).append("\", ")
            if (workId == null) append("\"work_id\": null, ")
            else append("\"work_id\": \"").append(J.esc(workId)).append("\", ")
            if (providerId == null) append("\"provider_id\": null, ")
            else append("\"provider_id\": \"").append(J.esc(providerId)).append("\", ")
            append("\"created_at\": ").append(createdAt).append("}")
        }
        AtomicLocalText.write(metaOf(id), j)
    }

    fun create(title: String, workId: String?): String {
        dir.mkdirs()
        val slug = title.trim().takeIf { it.isNotEmpty() } ?: "chat"
        val base = slug.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "chat" }.take(24)
        var id = base
        var i = 2
        while (dirOf(id).exists() || list().any { it.id == id }) { id = "$base-$i"; i++ }
        dirOf(id).mkdirs()
        writeMeta(id, title.trim().ifEmpty { base }, workId, nextCreatedAt())
        return id
    }

    fun list(): List<Session> {
        val ds = dir.listFiles { f -> f.isDirectory } ?: return emptyList()
        return ds.mapNotNull { d ->
            val j = metaOf(d.name).takeIf { it.isFile }?.readText() ?: return@mapNotNull null
            fun g(key: String, default: String = ""): String =
                Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(j)
                    ?.groupValues?.get(1)?.let { unescJson(it) } ?: default
            fun b(key: String): String? =
                Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(j)
                    ?.groupValues?.get(1)?.let { unescJson(it) }
            fun n(key: String): Long =
                Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(j)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            Session(d.name, g("title", d.name), b("work_id"), n("created_at"), b("provider_id"))
        }.sortedByDescending { it.createdAt }
    }

    fun get(id: String): Session? { validateId(id); return list().firstOrNull { it.id == id } }

    fun rename(id: String, title: String) {
        val s = get(id) ?: throw SessionsError("unknown session: $id")
        writeMeta(id, title.trim().ifEmpty { s.title }, s.workId, s.createdAt, s.providerId)
    }

    /** Bind (or unbind, null) this session to a specific provider. Null =
     *  follow the globally active provider. */
    fun bindProvider(id: String, providerId: String?) {
        val s = get(id) ?: throw SessionsError("unknown session: $id")
        writeMeta(id, s.title, s.workId, s.createdAt, providerId)
    }

    /** Export the session as shareable plain text (Markdown-ish), pure JVM.
     *  Used by the system share sheet — works with any messaging app. */
    fun exportText(id: String): String {
        val s = get(id) ?: throw SessionsError("unknown session: $id")
        val msgs = load(id)
        val sb = StringBuilder()
        sb.append("# ").append(s.title).append("\n\n")
        sb.append("_Exported from LOLA Aigentic · ").append(msgs.size).append(" message(s)_\n\n")
        for (m in msgs) {
            val who = when (m.role) {
                "user" -> "**You**"
                "user_local" -> "**You (local-only)**"
                "user_cloud" -> "**You**"
                "assistant" -> "**LOLA**"
                "assistant_local" -> "**LOLA (local-only)**"
                "assistant_cloud" -> "**LOLA**"
                "agent" -> "**LOLA agent**"
                "tool" -> "> _tool_"
                else -> "**${m.role}**"
            }
            if (m.role == "tool") sb.append(who).append(": ").append(m.content).append("\n")
            else sb.append(who).append(": \n").append(m.content).append("\n\n")
        }
        sb.append("_Evidence labels (E0–E3) in the text are the app's honest sourcing tags._")
        return sb.toString()
    }

    fun delete(id: String): Boolean {
        validateId(id)
        val d = dirOf(id)
        if (!d.exists()) return false
        d.listFiles()?.forEach { it.delete() }
        return d.delete()
    }

    @Synchronized fun load(id: String): List<ChatMessage> {
        validateId(id)
        val f = logOf(id)
        if (!f.isFile) return emptyList()
        return f.readLines().mapNotNull { line ->
            val t = line.indexOf('\t')
            if (t <= 0) return@mapNotNull null
            ChatMessage(line.substring(0, t), line.substring(t + 1))
        }
    }

    @Synchronized fun append(id: String, msg: ChatMessage) {
        validateId(id)
        // Never recreate a deleted session as an orphan log directory.
        // Missing metadata is a real consistency error, not a new session.
        if (!metaOf(id).isFile) throw SessionsError("unknown session: $id")
        logOf(id).appendText(msg.role + "\t" + msg.content.replace("\r", " ").replace("\n", " ") + "\n")
    }

    /** Clear = drop the session's messages; the session no longer appears in
     *  [list] (its directory is removed). The UI recreates a fresh session
     *  when the user wants to keep the thread going. */
    fun clear(id: String): Boolean {
        validateId(id)
        val d = dirOf(id)
        if (!d.exists()) return false
        d.listFiles()?.forEach { it.delete() }
        return d.delete()
    }
}
