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

    override fun generate(prompt: String, maxNewTokens: Int): String {
        check(nativeAvailable) { "GGUF JNI runtime is unavailable" }
        require(maxNewTokens in 1..2048)
        return nativeGenerate(prompt, maxNewTokens)
    }

    override fun unload() {
        if (nativeAvailable) nativeUnload()
    }

    private external fun nativeLoadModel(path: String, threads: Int, contextTokens: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxNewTokens: Int): String
    private external fun nativeUnload()
}
