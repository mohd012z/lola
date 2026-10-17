package com.msa.lola.engine

class JniGgufNativeBridge : GgufNativeBridge {
    private var nativeAvailable = false

    init {
        nativeAvailable = try {
            System.loadLibrary("lola_llama")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun loadModel(path: String, config: GgufRuntimeConfig): Boolean =
        nativeAvailable && nativeLoadModel(path, config.threads, config.contextTokens)

    // system is the system/persona instruction ("" = none); the JNI applies
    // the model's chat template to (system, prompt). Defaults live on the
    // interface (overrides may not redeclare them).
    override fun generate(prompt: String, maxNewTokens: Int, system: String): String {
        check(nativeAvailable) { "GGUF JNI runtime is unavailable" }
        require(maxNewTokens in 1..8192)
        return nativeGenerate(prompt, maxNewTokens, system)
    }

    override fun unload() {
        if (nativeAvailable) nativeUnload()
    }

    private external fun nativeLoadModel(path: String, threads: Int, contextTokens: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxNewTokens: Int, system: String): String
    private external fun nativeUnload()

    // True only when this .so was compiled WITH the pinned llama.cpp tree
    // (LOLA_HAS_LLAMA_CPP) — false for the stub build (loads fine, but every
    // loadModel returns false). The Models UI uses it to warn BEFORE a
    // download (offline deep-dive: the stub runtime made offline "rubbish").
    fun runtimePackaged(): Boolean = nativeRuntimePackaged()
    private external fun nativeRuntimePackaged(): Boolean
}