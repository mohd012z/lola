package com.lola.aigentic

import java.io.File

/** One local engine per process, shared by all chats. No cloud fallback. */
object LocalGguf {
    private val available = runCatching { System.loadLibrary("lola_llama"); true }.getOrDefault(false)
    private val queue = InferenceQueue(8)
    private val control = Any()
    @Volatile private var running = false
    @Volatile private var phase = "Idle"
    @Volatile private var loaded: String? = null
    @Volatile private var routedModel = ""
    private external fun nativeLoadModel(path: String, threads: Int, contextTokens: Int): Boolean
    private external fun nativeGenerate(prompt: ByteArray, maxNewTokens: Int): ByteArray
    private external fun nativePreview(): ByteArray
    private var owner: String? = null
    private external fun nativeUnload()
    private external fun nativeBegin(timeoutSeconds: Int)
    private external fun nativeCancel()
    private external fun nativeStatus(): String
    private external fun nativeEnd()
    private external fun nativeThreads(count: Int): Boolean
    private external fun nativeAborted(): Boolean

    fun offline(root: File): Boolean = File(root, ".local-only").isFile
    fun setOffline(root: File, enabled: Boolean) {
        root.mkdirs()
        if (enabled) File(root, ".local-only").writeText("1") else File(root, ".local-only").delete()
    }
    fun selected(root: File): Boolean = ModelStore.loadActiveModelId(root)?.let { ModelStore(root).get(it) } != null
    fun isAvailable(): Boolean = available
    fun isBusy(): Boolean = queue.isBusy()
    fun requestState(requestOwner: String): String = queue.state(requestOwner)
    fun ownerStatus(requestOwner: String): String = synchronized(control) {
        if (running && owner == requestOwner) status() else queue.state(requestOwner)
    }
    fun readiness(root: File): String {
        val id = ModelStore.loadActiveModelId(root)
        val model = id?.let { ModelStore(root).get(it) }
        val valid = model?.let { val f = File(it.path); f.isFile && f.length() == it.sizeBytes } == true
        val imported = ModelStore(root).listModels().size
        val routed = ModelRoles.resolve(root,"CHAT")
        return "[L0 · runtime status] Native engine: " + (if (available) "available" else "unavailable") +
            "; imported GGUFs: " + imported + "; selected GGUF: " + (id ?: "none") + "; CHAT route: " + (routed ?: "none") + "; selected file: " + (if (valid) "present (size matched)" else "not ready") +
            "; inference: " + (if (queue.isBusy()) "busy" else "idle") + ". Model execution has not been tested by this status check."
    }
    fun probe(root:File,requestOwner:String,cancelled:()->Boolean={false}):String {
        val start=System.nanoTime()
        val raw=answer(root,"Reply with exactly OK.",emptyList(),"Answer briefly without explanation.",requestOwner,maxTokensOverride=12,timeoutSeconds=60,roleOverride="CHAT",cancelled=cancelled)
        val visible=FrugalChat.visible(raw)
        val ms=(System.nanoTime()-start)/1_000_000L
        return "[Native GGUF probe · elapsed "+ms+" ms including queue]\n"+(if(visible.trim().trimEnd('.').equals("OK",true)) "PASS: returned OK" else "Inference returned output, exact OK check did not pass.")+"\nOutput: "+visible.take(160)
    }
    fun status(): String = if (!available) "Native library unavailable" else if (running)
        runCatching { nativeStatus() + if (routedModel.isNotEmpty()) " · " + routedModel else "" }.getOrDefault(phase) else phase
    fun stop(requestOwner: String): Boolean = synchronized(control) {
        val cancelled = queue.cancel(requestOwner)
        if (cancelled && running && owner == requestOwner) nativeCancel()
        cancelled
    }
    fun stop(): Boolean = synchronized(control) {
        owner?.let { stop(it) } ?: false
    }

    fun threads(root: File): Int = runCatching { File(root, ".threads").readText().trim().toInt() }
        .getOrDefault(4).takeIf { it in listOf(2,4,6,8) } ?: 4

    fun setThreads(root: File, count: Int): Boolean = synchronized(control) {
        if (queue.isBusy() || count !in listOf(2,4,6,8)) return@synchronized false
        root.mkdirs()
        File(root, ".threads").writeText(count.toString())
        true
    }

    fun profile(root: File): CompactPrompt.Profile = runCatching {
        CompactPrompt.Profile.valueOf(File(root, ".performance").readText().trim())
    }.getOrDefault(CompactPrompt.Profile.TURBO)

    fun setProfile(root: File, name: String): Boolean = synchronized(control) {
        if (queue.isBusy()) return@synchronized false
        val selected = runCatching { CompactPrompt.Profile.valueOf(name) }.getOrNull() ?: return@synchronized false
        root.mkdirs()
        File(root, ".performance").writeText(selected.name)
        true
    }

    fun preview(requestOwner: String): String = synchronized(control) {
        if (!available || !running || owner != requestOwner) return@synchronized ""
        // A token can end in the middle of a UTF-8 sequence; omit that incomplete suffix.
        runCatching { nativePreview().toString(Charsets.UTF_8).trimEnd('\uFFFD') }.getOrDefault("")
    }

    fun answer(root: File, prompt: String, history: List<ChatMessage>, template: String, requestOwner: String? = null, maxTokensOverride: Int? = null, timeoutSeconds: Int = 180, roleOverride: String? = null, modelOverride: String? = null, allowEmpty: Boolean = false, cancelled: () -> Boolean = { false }): String {
        check(!cancelled()) { "Request cancelled" }
        check(available) { "Native llama.cpp unavailable in this APK" }
        val ticket = queue.acquire(requestOwner ?: "legacy:" + Thread.currentThread().id)
        var begun = false
        try {
            synchronized(control) {
                check(!ticket.cancelled && !cancelled()) { "Request cancelled" }
                nativeBegin(timeoutSeconds.coerceIn(30, 300))
                begun = true
                phase = "Preparing model"
                owner = ticket.owner
                routedModel = ""
                running = true
            }
            val role = roleOverride ?: ModelRoles.classify(prompt)
            val id = modelOverride ?: ModelRoles.resolve(root, role) ?: error("Select an imported instruction GGUF model")
            val model = ModelStore(root).get(id) ?: error("Active GGUF not found")
            routedModel = (model.totalParams?.let { if (it < Envelope.TINY_PARAM_CUTOFF) "L5" else "L6" } ?: "LOCAL") + " · $role: $id"
            val file = File(model.path)
            check(file.isFile && file.length() == model.sizeBytes) { "GGUF file incomplete; reimport it" }
            val signature = file.canonicalPath + ":" + file.length() + ":" + file.lastModified()
            check(!nativeAborted()) { nativeStatus() }
            if (loaded != signature) {
                loaded = null
                check(nativeLoadModel(file.absolutePath, threads(root), 2048)) {
                    if (nativeAborted()) nativeStatus() else "GGUF load failed: unsupported model or insufficient memory"
                }
                loaded = signature
            }
            check(!nativeAborted()) { nativeStatus() }
            check(nativeThreads(threads(root))) { if (nativeAborted()) nativeStatus() else "Cannot configure CPU threads" }
            val skillTemplate = SkillMemory.decorate(root, role, template)
            val plan = CompactPrompt.plan(prompt, history, skillTemplate, profile(root))
            val response = nativeGenerate(plan.text.toByteArray(Charsets.UTF_8), (maxTokensOverride ?: plan.maxTokens).coerceIn(1, 1024)).toString(Charsets.UTF_8)
            check(!ticket.cancelled && !cancelled() && !nativeAborted()) { "Request cancelled or timed out" }
            check(allowEmpty || response.isNotBlank()) { "Model generated no text; try a shorter prompt" }
            phase = "Local reply complete · " + nativeStatus()
            return response
        } catch (e: Exception) {
            // A failed/aborted decode may leave the hybrid model state unusable; reload next request.
            loaded = null
            phase = "Local request ended: " + (e.message ?: e.javaClass.simpleName)
            throw e
        } finally {
            try {
                synchronized(control) {
                    running = false
                    owner = null
                    if (begun) nativeEnd()
                }
            } finally { queue.release(ticket) }
        }
    }
}
