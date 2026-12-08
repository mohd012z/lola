package com.lola.aigentic

import java.io.File
import java.util.concurrent.locks.ReentrantLock

/** One local engine per process, shared by all chats. No cloud fallback. */
object LocalGguf {
    private val available = runCatching { System.loadLibrary("lola_llama"); true }.getOrDefault(false)
    private val gate = ReentrantLock()
    private val control = Any()
    @Volatile private var running = false
    @Volatile private var phase = "Idle"
    private var loaded: String? = null
    @Volatile private var routedModel = ""
    private external fun nativeLoadModel(path: String, threads: Int, contextTokens: Int): Boolean
    private external fun nativeGenerate(system:ByteArray,prompt:ByteArray,maxNewTokens:Int,temperature:Float,patchGrammar:Boolean):ByteArray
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
    fun isBusy(): Boolean = running
    fun status(): String = if (!available) "Native library unavailable" else if (running)
        runCatching { nativeStatus() + if (routedModel.isNotEmpty()) " · " + routedModel else "" }.getOrDefault(phase) else phase
    fun stop(): Boolean = synchronized(control) {
        if (!running) false else { nativeCancel(); true }
    }

    fun threads(root: File): Int = runCatching { File(root, ".threads").readText().trim().toInt() }
        .getOrDefault(4).takeIf { it in listOf(2,4,6,8) } ?: 4

    fun setThreads(root: File, count: Int): Boolean = synchronized(control) {
        if (running || count !in listOf(2,4,6,8)) return@synchronized false
        root.mkdirs()
        File(root, ".threads").writeText(count.toString())
        true
    }

    fun profile(root: File): CompactPrompt.Profile = runCatching {
        CompactPrompt.Profile.valueOf(File(root, ".performance").readText().trim())
    }.getOrDefault(CompactPrompt.Profile.TURBO)

    fun setProfile(root: File, name: String): Boolean = synchronized(control) {
        if (running) return@synchronized false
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

    fun answer(root: File, prompt: String, history: List<ChatMessage>, template: String, requestOwner: String? = null, maxTokensOverride: Int? = null, timeoutSeconds: Int = 180, roleOverride: String? = null): String {
        check(available) { "Native llama.cpp unavailable in this APK" }
        check(gate.tryLock()) { "Local model busy in another chat; use STOP or retry" }
        try {
            synchronized(control) {
                nativeBegin(timeoutSeconds.coerceIn(30, 300))
                phase = "Preparing model"
                owner = requestOwner
                routedModel = ""
                running = true
            }
            val resource = UnifiedResourceMonitor.decision()
            if (!resource.allowLocalInference) {
                if (loaded != null && resource.unloadInactiveModels) {
                    loaded = null
                    nativeUnload()
                }
                error("Local inference paused: " + resource.reasons.joinToString(", "))
            }
            val effectiveThreads = minOf(threads(root), resource.maxThreads)
            val role = roleOverride ?: ModelRoles.classify(prompt)
            val id = ModelRoles.resolve(root, role) ?: error("Select an imported instruction GGUF model")
            routedModel = "$role: $id"
            val model = ModelStore(root).get(id) ?: error("Active GGUF not found")
            val file = File(model.path)
            check(file.isFile && file.length() == model.sizeBytes) { "GGUF file incomplete; reimport it" }
            val context=minOf(NativeContextPolicy.choose(profile(root),model.contextLength,model.sizeBytes),resource.maxContextTokens)
            val signature = file.canonicalPath + ":" + file.length() + ":" + file.lastModified()+":"+context
            check(!nativeAborted()) { nativeStatus() }
            if (loaded != signature) {
                loaded = null
                check(nativeLoadModel(file.absolutePath, effectiveThreads, context)) {
                    if (nativeAborted()) nativeStatus() else "GGUF load failed: unsupported model or insufficient memory"
                }
                loaded = signature
            }
            check(!nativeAborted()) { nativeStatus() }
            check(nativeThreads(effectiveThreads)) { if (nativeAborted()) nativeStatus() else "Cannot configure CPU threads" }
            val skillTemplate = SkillMemory.decorate(root, role, template)
            val plan=CompactPrompt.plan(prompt,history,skillTemplate,profile(root),role)
            val response=nativeGenerate(plan.system.toByteArray(Charsets.UTF_8),plan.body.removePrefix("User: ").toByteArray(Charsets.UTF_8),(maxTokensOverride?:plan.maxTokens).coerceIn(1,resource.maxNewTokens),plan.temperature,prompt.startsWith("Propose one small source replacement. Return ONLY a JSON object")).toString(Charsets.UTF_8)
            check(!nativeAborted()) { nativeStatus() }
            check(response.isNotBlank()) { "Model generated no text; try a shorter prompt" }
            phase = "Local reply complete · " + nativeStatus()
            return response
        } catch (e: Exception) {
            phase = "Local request ended: " + (e.message ?: e.javaClass.simpleName)
            throw e
        } finally {
            try {
                synchronized(control) {
                    running = false
                    owner = null
                    nativeEnd()
                }
            } finally { gate.unlock() }
        }
    }
}
