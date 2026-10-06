package com.msa.lola.engine

/** Boundary between Kotlin orchestration and the native GGUF runtime.
 * Implementations must return false when a model cannot be loaded and must
 * never fabricate model output when the native runtime is unavailable.
 */
interface GgufNativeBridge {
    fun loadModel(path: String): Boolean
    fun generate(prompt: String): String
    fun unload()
}

/** Safe default until a JNI-backed runtime is packaged in the APK. */
class UnavailableGgufNativeBridge : GgufNativeBridge {
    override fun loadModel(path: String) = false
    override fun generate(prompt: String): String =
        error("GGUF native runtime is unavailable")
    override fun unload() = Unit
}
