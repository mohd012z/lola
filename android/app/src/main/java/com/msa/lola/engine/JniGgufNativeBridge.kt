package com.msa.lola.engine

/**
 * JNI-backed implementation used by the Android app when the packaged
 * lola_llama native library is available. Native failures fail closed.
 */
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

    override fun loadModel(path: String): Boolean =
        nativeAvailable && nativeLoadModel(path)

    override fun generate(prompt: String): String {
        check(nativeAvailable) { "GGUF JNI runtime is unavailable" }
        return nativeGenerate(prompt)
    }

    override fun unload() {
        if (nativeAvailable) nativeUnload()
    }

    private external fun nativeLoadModel(path: String): Boolean
    private external fun nativeGenerate(prompt: String): String
    private external fun nativeUnload()
}
