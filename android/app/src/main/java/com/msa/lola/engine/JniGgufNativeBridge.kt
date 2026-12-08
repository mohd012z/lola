package com.msa.lola.engine

class JniGgufNativeBridge : GgufNativeBridge {
    private var nativeAvailable = false
    private var detail = ""

    init {
        nativeAvailable = try {
            System.loadLibrary("lola_llama")
            nativeRuntimeLinked().also { if (!it) detail = "Native runtime not linked" }
        } catch (e: UnsatisfiedLinkError) {
            detail = "JNI link failed: ${e.message}"
            false
        } catch (e: SecurityException) {
            detail = "JNI security error: ${e.message}"
            false
        }
    }

    override fun loadModel(path: String, config: GgufRuntimeConfig): Boolean {
        if (!nativeAvailable) return false
        return try {
            nativeLoadModel(path, config.threads, config.contextTokens).also {
                detail = if (it) "" else nativeLastError().ifBlank { "Native loader rejected model" }
            }
        } catch (e: LinkageError) {
            detail = "JNI invocation failed: ${e.message}"
            false
        }
    }

    override fun lastError(): String = detail.ifBlank { "Native model load failed" }
    private external fun nativeRuntimeLinked(): Boolean
    private external fun nativeLastError(): String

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