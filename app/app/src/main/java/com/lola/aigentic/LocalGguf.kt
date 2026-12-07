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
    private external fun nativeLoadModel(path: String, threads: Int, contextTokens: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxNewTokens: Int): String
    private external fun nativeUnload()
    private external fun nativeBegin(timeoutSeconds: Int)
    private external fun nativeCancel()
    private external fun nativeStatus(): String
    private external fun nativeEnd()
    private external fun nativeAborted(): Boolean

    fun offline(root: File): Boolean = File(root, ".local-only").isFile
    fun setOffline(root: File, enabled: Boolean) {
        root.mkdirs()
        if (enabled) File(root, ".local-only").writeText("1") else File(root, ".local-only").delete()
    }
    fun selected(root: File): Boolean = ModelStore.loadActiveModelId(root)?.let { ModelStore(root).get(it) } != null
    fun isBusy(): Boolean = running
    fun status(): String = if (!available) "Native library unavailable" else if (running)
        runCatching { nativeStatus() }.getOrDefault(phase) else phase
    fun stop(): Boolean = synchronized(control) {
        if (!running) false else { nativeCancel(); true }
    }

    fun answer(root: File, prompt: String, history: List<ChatMessage>, template: String): String {
        check(available) { "Native llama.cpp unavailable in this APK" }
        check(gate.tryLock()) { "Local model busy in another chat; use STOP or retry" }
        try {
            synchronized(control) {
                nativeBegin(120)
                phase = "Preparing model"
                running = true
            }
            val id = ModelStore.loadActiveModelId(root) ?: error("Select an imported instruction GGUF model")
            val model = ModelStore(root).get(id) ?: error("Active GGUF not found")
            val file = File(model.path)
            check(file.isFile && file.length() == model.sizeBytes) { "GGUF file incomplete; reimport it" }
            val signature = file.canonicalPath + ":" + file.length() + ":" + file.lastModified()
            check(!nativeAborted()) { "Local inference cancelled or timed out" }
            if (loaded != signature) {
                loaded = null
                check(nativeLoadModel(file.absolutePath, 4, 2048)) {
                    if (nativeAborted()) "Model loading cancelled or timed out" else "GGUF load failed: unsupported model or insufficient memory"
                }
                loaded = signature
            }
            check(!nativeAborted()) { "Local inference cancelled or timed out" }
            val recent = history.filter { it.role == "user" || it.role == "assistant" }
                .filterNot { it.role == "assistant" && (it.content.startsWith("[L0") || it.content.startsWith("[L7") || it.content.startsWith("[LOCAL")) }
                .takeLast(4).joinToString("\n") { it.role + ": " + it.content.take(250) }
            val input = template.take(300) + "\n" + recent + "\nUser: " + prompt.take(3000)
            val response = nativeGenerate(input, if (prompt.length < 80) 64 else 128)
            check(!nativeAborted()) { "Local inference cancelled or timed out" }
            check(response.isNotBlank()) { "Model generated no text; try a shorter prompt" }
            phase = "Local reply complete"
            return response
        } catch (e: Exception) {
            phase = "Local request ended: " + (e.message ?: e.javaClass.simpleName)
            throw e
        } finally {
            try {
                synchronized(control) {
                    running = false
                    nativeEnd()
                }
            } finally { gate.unlock() }
        }
    }
}
