package com.lola.aigentic

import java.io.File
import java.net.HttpURLConnection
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

/** JSON string escaping (backslashes first — order matters). */
internal object J {
    fun esc(s: String): String = s.replace("\\", "\\\\")
        .replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
}

/** JSON string un-escaping (inverse of [J.esc]; placeholder-safe order). */
internal fun unescJson(s: String): String = s
    .replace("\\\\", "\u0000").replace("\\n", "\n").replace("\\t", "\t")
    .replace("\\\"", "\"").replace("\u0000", "\\")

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

interface CredentialCodec {
    fun seal(id:String,plain:String):String
    fun open(id:String,sealed:String):String
}

class ProviderStore(private val dir: File,private val codec:CredentialCodec?=null) {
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
        val f=file(p.id)
        val json=org.json.JSONObject().put("id",norm.id).put("name",norm.name).put("base_url",norm.baseUrl)
            .put("model",norm.model).put("enabled",norm.enabled).put("format",norm.format.ifBlank{"openai"})
        if(codec!=null){
            json.put("api_key","")
            if(norm.apiKey.isNotBlank())json.put("api_key_encrypted",codec.seal(norm.id,norm.apiKey))
        }else json.put("api_key",norm.apiKey)
        val temp=File.createTempFile("provider-",".tmp",dir)
        try {
            temp.setReadable(false,false);temp.setWritable(false,false)
            temp.setReadable(true,true);temp.setWritable(true,true)
            java.io.FileOutputStream(temp).use{it.write(json.toString().toByteArray(Charsets.UTF_8));it.fd.sync()}
            check(temp.renameTo(f)){"Provider credential save failed"}
        }finally{temp.delete()}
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
                val j=org.json.JSONObject(f.readText(Charsets.UTF_8))
                val id=j.optString("id",f.name.removeSuffix(".json"))
                validateId(id)
                require(f.name==id+".json"){"Provider identity mismatch"}
                val encrypted=j.optString("api_key_encrypted","")
                val plain=j.optString("api_key","")
                val key=if(encrypted.isNotBlank())(codec?:error("Encrypted credentials require device vault")).open(id,encrypted) else plain
                val p=Provider(id,j.optString("name",id),j.optString("base_url"),key,j.optString("model"),j.optBoolean("enabled"),j.optString("format","openai").ifBlank{"openai"})
                if(codec!=null&&encrypted.isBlank()&&plain.isNotBlank())save(p)
                p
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

data class ChatMessage(val role: String, val content: String, val localOnly: Boolean = false)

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

    private fun explain(code: Int, host: String, body: String): String = when {
        code in 300..399 -> "HTTP $code: redirect blocked; verify endpoint"
        code == 401 || code == 403 -> "HTTP $code: authorization denied; check token scope"
        code == 404 && host.endsWith(".hf.space") -> "HTTP 404: private Space access or endpoint rejected; run Test connection"
        code == 429 -> "HTTP 429: provider rate limit; retry later"
        code == 503 -> "HTTP 503: provider sleeping or unavailable"
        body.trimStart().startsWith("<") -> "HTTP $code: gateway returned HTML, not AI JSON"
        else -> "HTTP $code: provider request rejected"
    }

    fun diagnose(p: Provider): String {
        val base = p.baseUrl.trimEnd('/').removeSuffix("/v1")
        val host = URL(base).host
        val msa = mapOf("mohd012z-msa-ai-hub.hf.space" to "msa-ai-hub",
                        "mohd012z-msa-hf-chat-turbo.hf.space" to "msa-hf-chat-turbo",
                        "mohd012z-msa-hf-chat.hf.space" to "msa-hf-chat")
        val repo = msa[host]
        fun get(address: String): String {
            val url = URL(address)
            require(url.protocol == "https" || p.apiKey.isBlank()) { "Use HTTPS for credentials" }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10000
                readTimeout = 15000
                requestMethod = "GET"
                if (p.apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer " + p.apiKey.trim())
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw ChatError(explain(code, url.host, ""))
                return conn.inputStream.bufferedReader().use { it.readText().take(32768) }
            } finally { conn.disconnect() }
        }
        if (repo != null) {
            require(base == "https://$host") { "Use the exact MSA HTTPS Space URL" }
            require(p.apiKey.isNotBlank()) { "Private Space requires an HF read token" }
            try { get("https://huggingface.co/api/whoami-v2") } catch (e: Exception) { throw ChatError("HF identity check failed: " + e.message) }
            try { get("https://huggingface.co/api/spaces/mohd012z/$repo") } catch (e: Exception) { throw ChatError("HF repository access failed: " + e.message) }
            try { get("$base/health") } catch (e: Exception) { throw ChatError("Token and repository access OK; Space gateway failed: " + e.message) }
        }
        val models = get("$base/v1/models")
        require(models.trimStart().startsWith("{")) { "Model endpoint did not return JSON" }
        require(models.contains(p.model)) { "Configured model not found in model list" }
        return "Connection OK: model listed; chat completion not tested"
    }

    /** Blocking call. [baseUrl] must be the host root (e.g.
     *  https://api.openai.com) — the client appends /v1/chat/completions. */
    open fun complete(p: Provider, messages: List<ChatMessage>): String = request(p,messages,null)

    /** Only the known CPU Space has this explicitly observed JSON-only contract. */
    internal fun msaCpuSpace(p:Provider):Boolean=runCatching{
        val u=URL(p.baseUrl)
        u.protocol=="https"&&u.host.equals("mohd012z-msa-ai-hub.hf.space",true)&&
            u.userInfo==null&&u.query==null&&u.ref==null&&u.path.trimEnd('/') in listOf("","/v1")&&
            (u.port==-1||u.port==443)
    }.getOrDefault(false)

    internal fun prepareMessages(p:Provider,messages:List<ChatMessage>):List<ChatMessage>{
        if(!msaCpuSpace(p))return messages.takeLast(32)
        require(messages.isNotEmpty()){"Empty chat"}
        val first=messages.firstOrNull()?.takeIf{it.role=="system"}
        val last=messages.last()
        val pinned=if(first!=null&&messages.size>1)listOf(first,last)else listOf(last)
        var remaining=6000-pinned.sumOf{it.content.length}
        require(remaining>=0){"MSA CPU Space: current request and system instructions exceed 6000 characters; shorten the request"}
        val from=if(first!=null)1 else 0
        val recent=mutableListOf<ChatMessage>()
        for(m in messages.subList(from.coerceAtMost(messages.lastIndex),messages.lastIndex).asReversed()){
            if(recent.size+pinned.size>=24||m.content.length>remaining)break
            recent.add(0,m);remaining-=m.content.length
        }
        return (if(first!=null&&messages.size>1)listOf(first)else emptyList())+recent+last
    }
    /** Opt-in SSE only when supported; no automatic retry or paid fallback. */
    fun completeStreaming(p: Provider, messages: List<ChatMessage>, onText: (String) -> Unit): String =
        if(msaCpuSpace(p))request(p,messages,null).also(onText)else request(p,messages,onText)

    private fun request(p: Provider, messages: List<ChatMessage>, onText: ((String) -> Unit)?): String {
        val base = p.baseUrl.trimEnd('/')
        val path = endpointPath(p)
        val url = URL(if (base.endsWith("/v1") && path.startsWith("/v1/")) base + path.removePrefix("/v1") else base + path)
        require(url.protocol=="https"||url.protocol=="http"){"Only HTTP(S) endpoints supported"}
        require(url.userInfo==null){"Credentials in URL are not supported"}
        require(url.protocol=="https"||p.apiKey.isBlank()){"Use HTTPS for credentials"}
        val prepared=prepareMessages(p,messages)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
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
            append("\"")
            if (onText != null) append(",\"stream\":true")
            append(",\"messages\":[")
            prepared.forEachIndexed { i, m ->
                if (i > 0) append(",")
                append("{\"role\":\"")
                append(J.esc(m.role.ifBlank { "user" }))
                append("\",\"content\":\"")
                append(J.esc(m.content))
                append("\"}")
            }
            append("]}")
        }
        var resp: String? = null
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (code in 200..299 && onText != null && conn.contentType.orEmpty().contains("text/event-stream",true)) {
                return stream?.bufferedReader()?.use { ChatResponseReader.sse(it,onText) }
                    ?: throw ChatError("Empty streaming response")
            }
            resp = stream?.bufferedReader()?.use { it.readText() }
            if (code !in 200..299) throw ChatError(explain(code, url.host, resp.orEmpty()))
        } catch (e: ChatError) {
            throw e
        } catch (e: Exception) {
            throw ChatError("request failed: " + e.message)
        } finally {
            conn.disconnect()
        }
        return ChatResponseReader.json(resp.orEmpty()).also { onText?.invoke(it) }
    }
}

/** Parse standard OpenAI-compatible response shapes. Ignore reasoning/tool data. */
object ChatResponseReader {
    fun json(raw: String): String {
        val value = try {
            org.json.JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
        } catch (e: Exception) { throw ChatClient.ChatError("Invalid provider chat completion") }
        if(value.isBlank()) throw ChatClient.ChatError("Provider returned no answer")
        return value
    }
    fun sse(reader: java.io.BufferedReader, onText: (String) -> Unit): String {
        val answer = StringBuilder()
        var finished = false
        while (true) {
            val line = reader.readLine() ?: break
            if (!line.startsWith("data:")) continue
            val data = line.substringAfter("data:").trim()
            if (data == "[DONE]") { finished = true; break }
            if (data.isEmpty()) continue
            val obj = org.json.JSONObject(data)
            if (obj.has("error")) throw ChatClient.ChatError("Provider stream returned an error")
            val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: continue
            val delta = choice.optJSONObject("delta")
            val text = delta?.opt("content") as? String ?: ""
            if(text.isNotEmpty()) {
                if(answer.length + text.length > 262144) throw ChatClient.ChatError("Response exceeds display limit")
                answer.append(text)
                onText(answer.toString())
            }
            if (choice.opt("finish_reason") is String) finished = true
        }
        if (!finished) throw ChatClient.ChatError("Provider stream interrupted before completion")
        if(answer.isBlank()) throw ChatClient.ChatError("Provider returned no answer")
        return answer.toString()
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
        meta(id).writeText(name.trim().ifEmpty { id })
        return id
    }

    fun addFile(workId: String, src: File, filename: String): WorkFile {
        validateId(workId)
        if (!src.isFile) throw WorksError("file not found: " + src.path)
        val wd = workDir(workId)
        if (!wd.isDirectory) throw WorksError("unknown work: $workId")
        val fileId = "f" + java.util.UUID.randomUUID().toString().replace("-", "")
        val dest = File(wd, fileId)
        val label = filename.ifBlank { src.name }.take(128)
        try {
            src.inputStream().use { fin -> dest.outputStream().use { fin.copyTo(it) } }
            File(wd, fileId + ".name").writeText(label)
            return WorkFile(workId, fileId, label, dest.length(), dest.absolutePath)
        } catch (e: Exception) {
            dest.delete()
            File(wd, fileId + ".name").delete()
            throw e
        }
    }

    /** Save a generated page in a new app-private workspace. Never overwrite imported data. */
    @Synchronized
    fun createGeneratedWebsite(html: String): Pair<String, WorkFile> {
        require(html.toByteArray(Charsets.UTF_8).size <= 256 * 1024) { "Generated file too large" }
        val id = createWork("Generated website")
        try {
            val wd = workDir(id)
            val fileId = "f" + java.util.UUID.randomUUID().toString().replace("-", "")
            val dest = File(wd, fileId)
            check(dest.createNewFile()) { "Generated file already exists" }
            dest.writeText(html, Charsets.UTF_8)
            File(wd, fileId + ".name").writeText("index.html")
            check(dest.readText(Charsets.UTF_8) == html) { "Generated file verification failed" }
            return id to WorkFile(id, fileId, "index.html", dest.length(), dest.absolutePath)
        } catch (e: Exception) {
            removeWork(id)
            throw e
        }
    }

    /** Save only a new app-private workspace. No overwrite, execution or network. */
    @Synchronized
    fun createPatchedCopy(filename:String,text:String):Pair<String,WorkFile> {
        require(filename.isNotBlank() && filename.length<=128 && !filename.any { it=='/'||it=='\\'||it=='\n'||it=='\r'||it=='\t' } && filename!="." && filename!="..") { "Invalid copy filename" }
        require(text.toByteArray(Charsets.UTF_8).size<=70*1024) { "Patched copy too large" }
        val id=createWork("Patched copy " + filename)
        try {
            val fileId="f"+java.util.UUID.randomUUID().toString().replace("-","")
            val wd=workDir(id)
            val dest=File(wd,fileId)
            check(dest.createNewFile()) { "Copy exists" }
            dest.writeText(text,Charsets.UTF_8)
            File(wd,fileId+".name").writeText(filename)
            check(dest.readText(Charsets.UTF_8)==text) { "Copy read-back mismatch" }
            return id to WorkFile(id,fileId,filename,dest.length(),dest.absolutePath)
        } catch(e:Exception) { removeWork(id); throw e }
    }

    /** Explicit archive reuse into a NEW work. Never overwrite or execute code. */
    @Synchronized
    fun createRecalledCopy(filename:String,text:String,sourceRef:String):Pair<String,WorkFile> {
        require(filename.isNotBlank()&&filename.length<=128&&filename!="."&&filename!=".."&&!filename.any{it=='/'||it=='\\'||it=='\n'||it=='\r'||it=='\t'}) { "Use a simple filename" }
        require(text.isNotEmpty()&&text.toByteArray(Charsets.UTF_8).size<=4*1024*1024) { "Recalled copy is empty or exceeds 4 MiB" }
        val id=createWork("Recalled "+filename)
        try {
            val fileId="f"+java.util.UUID.randomUUID().toString().replace("-","")
            val wd=workDir(id)
            val dest=File(wd,fileId)
            check(dest.createNewFile()) { "Copy exists" }
            dest.writeText(text,Charsets.UTF_8)
            File(wd,fileId+".name").writeText(filename)
            File(wd,"source-ref.txt").writeText(sourceRef)
            check(dest.readText(Charsets.UTF_8)==text) { "Recalled copy read-back mismatch" }
            return id to WorkFile(id,fileId,filename,dest.length(),dest.absolutePath)
        } catch(e:Exception){removeWork(id);throw e}
    }

    fun removeFile(workId: String, fileId: String): Boolean {
        validateId(workId)
        if (fileId.contains('/') || fileId.contains('\\')) throw WorksError("invalid file id")
        val removed = File(workDir(workId), fileId).delete()
        if (removed) File(workDir(workId), fileId + ".name").delete()
        return removed
    }

    fun files(workId: String): List<WorkFile> {
        validateId(workId)
        val wd = workDir(workId)
        val files = wd.listFiles { f -> f.isFile && f.name.startsWith("f") && !f.name.contains('.') } ?: return emptyList()
        return files.map { f ->
            val label = File(wd, f.name + ".name").takeIf { it.isFile }?.readText()?.take(128) ?: f.name
            WorkFile(workId, f.name, label, f.length(), f.absolutePath)
        }
            .sortedBy { it.path }
    }

    private fun meta(id: String) = File(workDir(id), "meta.txt")
    private fun foldersFile(id: String) = File(workDir(id), "folders.json")

    private fun writeFolders(workId: String, list: List<WorkFolder>) {
        foldersFile(workId).writeText(
            list.joinToString(",", "[", "]") {
                "{\"folder_id\": \"${J.esc(it.folderId)}\", \"name\": \"${J.esc(it.name)}\", \"uri\": \"${J.esc(it.uri)}\"}"
            }
        )
    }

    fun folders(workId: String): List<WorkFolder> {
        validateId(workId)
        val f = foldersFile(workId)
        if (!f.isFile) return emptyList()
        return try {
            val j = f.readText()
            val out = mutableListOf<WorkFolder>()
            for (obj in j.substringAfter('[').substringBeforeLast(']').split('}')) {
                if (!obj.contains('{')) continue
                fun g(key: String): String =
                    Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(obj)
                        ?.groupValues?.get(1)?.let { unescJson(it) } ?: ""
                val fid = g("folder_id"); val nm = g("name"); val uri = g("uri")
                if (fid.isNotBlank()) out += WorkFolder(workId, fid, nm.ifBlank { fid }, uri)
            }
            out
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
 *                           (role: user|assistant|agent|tool)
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
        metaOf(id).writeText(j)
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
        val ds=dir.listFiles { f -> f.isDirectory } ?: return emptyList()
        return ds.mapNotNull { d -> runCatching { get(d.name) }.getOrNull() }.sortedByDescending { it.createdAt }
    }
    fun get(id:String):Session? {
        validateId(id)
        val f=metaOf(id)
        if(!f.isFile)return null
        val obj=runCatching { org.json.JSONObject(f.readText(Charsets.UTF_8)) }.getOrNull() ?: return null
        fun nullable(key:String):String?=if(obj.isNull(key))null else obj.optString(key).takeIf { it.isNotBlank() }
        return Session(id,obj.optString("title",id),nullable("work_id"),obj.optLong("created_at",0),nullable("provider_id"))
    }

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
                "assistant" -> "**LOLA**"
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

    data class Entry(val row: Long,val message: ChatMessage)
    data class Page(val entries: List<Entry>,val total: Long,val hasOlder: Boolean) {
        val before: Long get() = entries.firstOrNull()?.row ?: 0L
    }
    private data class CachedPage(val bytes:Long,val modified:Long,val page:Page)
    private val tailCache=LinkedHashMap<String,CachedPage>(16,0.75f,true)
    private data class CachedCount(val bytes:Long,val modified:Long,val count:Long)
    private val countCache=LinkedHashMap<String,CachedCount>(64,0.75f,true)
    companion object {
        private val locks=Array(64){Any()}
    }
    private fun lock(id:String):Any=locks[(logOf(id).absolutePath.hashCode() and Int.MAX_VALUE)%locks.size]
    private fun decode(line:String):ChatMessage? {
        val t=line.indexOf('\t')
        if(t<=0)return null
        val role=line.substring(0,t)
        val raw=line.substring(t+1)
        return if(role.startsWith("v3:")||role.startsWith("v2:")) {
            val privateLocal=role.startsWith("v3:")
            runCatching { ChatMessage(role.substringAfter(':'),org.json.JSONArray("["+raw+"]").getString(0),privateLocal) }.getOrNull()
        } else ChatMessage(role,raw)
    }
    /** Stream canonical rows with stable 1-based source IDs; no history count cap. */
    fun visit(id:String,visitor:(Long,ChatMessage)->Boolean) {
        validateId(id)
        synchronized(lock(id)) {
            val f=logOf(id)
            if(!f.isFile || !metaOf(id).isFile)return
            f.bufferedReader(Charsets.UTF_8).use { reader ->
                var row=0L
                while(true) {
                    val line=reader.readLine() ?: break
                    row++
                    val m=decode(line) ?: continue
                    if(!visitor(row,m))break
                }
            }
        }
    }
    private fun index(id:String)=ArchiveIndex(logOf(id),::decode)
    data class MatchStats(val total:Long,val candidates:Long,val indexed:Boolean,val newRows:Long)
    /** Index narrows candidate reads; canonical streaming remains the fallback. */
    fun visitMatching(id:String,query:Set<String>,explicit:Set<Long>,visitor:(Long,ChatMessage)->Unit):MatchStats {
        validateId(id)
        synchronized(lock(id)) {
            if(!metaOf(id).isFile)return MatchStats(0,0,false,0)
            val derived=index(id)
            try {
                val r=derived.matching(query,explicit,visitor)
                return MatchStats(r.total,r.candidates,r.indexed,r.newRows)
            } catch(_:Exception) {
                derived.invalidate()
                var total=0L
                var matches=0L
                visit(id) { row,m ->
                    total++
                    if(row in explicit||query.any{m.content.lowercase(Locale.ROOT).contains(it)}){
                        visitor(row,m);matches++
                    }
                    true
                }
                return MatchStats(total,matches,false,0)
            }
        }
    }
    /** A bounded display page, not an archive limit. Cache unchanged latest pages. */
    fun page(id:String,beforeExclusive:Long=Long.MAX_VALUE,limit:Int=80):Page {
        validateId(id)
        val cap=limit.coerceIn(1,200)
        val f=logOf(id)
        val latest=beforeExclusive==Long.MAX_VALUE
        val key=id+":"+cap
        synchronized(lock(id)) {
            val bytes=f.length()
            val modified=f.lastModified()
            if(latest) synchronized(tailCache) {
                tailCache[key]?.takeIf { it.bytes==bytes && it.modified==modified && metaOf(id).isFile }?.let { return it.page }
            }
            val derived=index(id)
            val page=try {
                if(!metaOf(id).isFile)Page(emptyList(),0,false) else derived.page(beforeExclusive,cap)
            } catch(_:Exception) {
                derived.invalidate()
                val queue=java.util.ArrayDeque<Entry>(cap)
                var count=0L
                var eligible=0L
                visit(id) { row,m ->
                    count++
                    if(row<beforeExclusive) {
                        eligible++
                        if(queue.size==cap)queue.removeFirst()
                        queue.addLast(Entry(row,m))
                    }
                    true
                }
                Page(queue.toList(),count,eligible>queue.size.toLong())
            }
            if(latest) synchronized(tailCache) {
                tailCache[key]=CachedPage(bytes,modified,page)
                while(tailCache.size>8)tailCache.remove(tailCache.keys.first())
            }
            synchronized(countCache) {
                countCache[id]=CachedCount(bytes,modified,page.total)
                while(countCache.size>1024)countCache.remove(countCache.keys.first())
            }
            return page
        }
    }
    fun recent(id:String,limit:Int=80):List<ChatMessage> = page(id,limit=limit).entries.map { it.message }
    fun count(id:String):Long {
        validateId(id)
        val f=logOf(id)
        synchronized(lock(id)) {
            synchronized(countCache) {
                countCache[id]?.takeIf { it.bytes==f.length()&&it.modified==f.lastModified()&&metaOf(id).isFile }?.let { return it.count }
            }
            if(!metaOf(id).isFile)return 0
            val derived=index(id)
            return try { derived.count() } catch(_:Exception){derived.invalidate();page(id,limit=80).total}
        }
    }
    fun knownCount(id:String):Long? {
        validateId(id)
        synchronized(lock(id)) {
            if(!metaOf(id).isFile)return null
            return runCatching { index(id).knownCount() }.getOrNull()
        }
    }
    fun at(id:String,row:Long):ChatMessage? {
        if(row<=0)return null
        validateId(id)
        synchronized(lock(id)) {
            if(!metaOf(id).isFile)return null
            val derived=index(id)
            return try { derived.at(row) } catch(_:Exception) {
                derived.invalidate()
                var result:ChatMessage?=null
                visit(id) { n,m -> if(n==row) { result=m;false } else n<row }
                result
            }
        }
    }
    fun delete(id: String): Boolean {
        validateId(id)
        synchronized(lock(id)) {
            val d=dirOf(id)
            if(!d.exists())return false
            d.listFiles()?.forEach { it.delete() }
            synchronized(tailCache) { tailCache.keys.removeAll { it.startsWith(id+":") } }
            synchronized(countCache) { countCache.remove(id) }
            return d.delete()
        }
    }
    fun load(id:String):List<ChatMessage> {
        val out=mutableListOf<ChatMessage>()
        visit(id) { _,m -> out.add(m);true }
        return out
    }
    fun append(id:String,msg:ChatMessage) {
        validateId(id)
        require(msg.role.matches(Regex("[a-zA-Z_]+"))) { "Invalid chat role" }
        synchronized(lock(id)) {
            require(metaOf(id).isFile) { "Chat session no longer exists" }
            val log=logOf(id)
            if(log.isFile&&log.length()>0) {
                val terminated=java.io.RandomAccessFile(log,"r").use { f -> f.seek(f.length()-1);f.read()==10 }
                if(!terminated)log.appendText("\n",Charsets.UTF_8)
            }
            log.appendText((if(msg.localOnly)"v3:" else "v2:")+msg.role+"\t"+org.json.JSONObject.quote(msg.content)+"\n",Charsets.UTF_8)
            synchronized(tailCache) { tailCache.keys.removeAll { it.startsWith(id+":") } }
            synchronized(countCache) { countCache.remove(id) }
        }
    }
    /** Explicit deletion only; no automatic pruning. */
    fun clear(id:String):Boolean=delete(id)
}
