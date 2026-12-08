package com.msa.lola.engine

data class GgufRuntimeConfig(
    val threads: Int = 4,
    val contextTokens: Int = 2048,
    val maxNewTokens: Int = 128,
) {
    init {
        require(threads in 1..16)
        require(contextTokens in 512..32768)
        require(maxNewTokens in 1..2048)
        require(maxNewTokens < contextTokens)
    }
}

data class LocalGenerationPreview(val stage: Int = 0, val tokens: Int = 0, val text: String = "")

interface GgufNativeBridge {
    fun loadModel(path: String, config: GgufRuntimeConfig = GgufRuntimeConfig()): Boolean
    fun generate(prompt: String, maxNewTokens: Int = 128): String
    fun unload()
    fun beginGeneration(timeoutMs: Int) = Unit
    fun cancelGeneration() = Unit
    fun endGeneration() = Unit
    fun preview(): LocalGenerationPreview = LocalGenerationPreview()
    fun lastError(): String = "Native model load failed"
}

class UnavailableGgufNativeBridge : GgufNativeBridge {
    override fun loadModel(path: String, config: GgufRuntimeConfig) = false
    override fun generate(prompt: String, maxNewTokens: Int): String =
        error("GGUF native runtime is unavailable")
    override fun unload() = Unit
}