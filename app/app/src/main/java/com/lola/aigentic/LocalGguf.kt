package com.lola.aigentic

import java.io.File

/** Shared single native engine for main chat and overlay. Local requests never invoke ChatClient. */
object LocalGguf {
    private val available = runCatching { System.loadLibrary("lola_llama"); true }.getOrDefault(false)
    private var loaded: String? = null
    private external fun nativeLoadModel(path: String, threads: Int, contextTokens: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxNewTokens: Int): String
    private external fun nativeUnload()

    fun offline(root: File): Boolean = File(root, ".local-only").isFile
    fun setOffline(root: File, enabled: Boolean) {
        root.mkdirs()
        if (enabled) File(root, ".local-only").writeText("1") else File(root, ".local-only").delete()
    }
    fun selected(root: File): Boolean = ModelStore.loadActiveModelId(root)?.let { ModelStore(root).get(it) } != null

    @Synchronized
    fun answer(root: File, prompt: String, history: List<ChatMessage>, template: String): String {
        check(available) { "Native llama.cpp unavailable in this APK" }
        val id = ModelStore.loadActiveModelId(root) ?: error("Select an imported instruction GGUF model")
        val model = ModelStore(root).get(id) ?: error("Active GGUF not found")
        val file = File(model.path)
        check(file.isFile && file.length() == model.sizeBytes) { "GGUF file incomplete; reimport it" }
        val signature = file.canonicalPath + ":" + file.length() + ":" + file.lastModified()
        if (loaded != signature) {
            loaded = null
            check(nativeLoadModel(file.absolutePath, 4, 2048)) { "GGUF load failed: unsupported model or insufficient memory" }
            loaded = signature
        }
        // Bound old history; never upload on a local failure. Actual token limit is enforced natively.
        val recent = history.filter { it.role == "user" || it.role == "assistant" }
            .takeLast(6).joinToString("\n") { it.role + ": " + it.content.take(350) }
        val input = template.take(350) + "\n" + recent + "\nUser: " + prompt.take(3500)
        val response = nativeGenerate(input, 128)
        check(response.isNotBlank()) { "Model generated no text; try a shorter prompt" }
        return response
    }
}
