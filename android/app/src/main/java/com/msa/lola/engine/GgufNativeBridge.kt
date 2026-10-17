package com.msa.lola.engine

data class GgufRuntimeConfig(
    // Offline deep-dive (2026-10-17, Anam: "offline still rubbish"): the old
    // defaults (2048 ctx / 128 maxNewTokens) were tuned for 135M toy models and
    // CUT real instruct answers mid-sentence — Qwen3-0.6B spends ~40 tokens
    // thinking before answering, so 128 was often only the thinking block.
    // 4096 ctx / 512 output lets a 0.5–1.7B instruct model give a complete
    // answer; the governor (CompactRuntimeOptimizer) still scales both DOWN
    // under thermal/memory pressure, and applyResourceDecision reloads the
    // model when the budget changes.
    val threads: Int = 4,
    val contextTokens: Int = 4096,
    val maxNewTokens: Int = 512,
) {
    init {
        require(threads in 1..16)
        require(contextTokens in 512..32768)
        require(maxNewTokens in 1..2048)
        require(maxNewTokens < contextTokens)
    }
}

interface GgufNativeBridge {
    fun loadModel(path: String, config: GgufRuntimeConfig = GgufRuntimeConfig()): Boolean
    // system is the persona/system instruction ("" = none). The JNI applies the
    // model's chat template to (system, prompt) — instruct models need it.
    fun generate(prompt: String, maxNewTokens: Int = 512, system: String = ""): String
    fun unload()
}

class UnavailableGgufNativeBridge : GgufNativeBridge {
    override fun loadModel(path: String, config: GgufRuntimeConfig) = false
    override fun generate(prompt: String, maxNewTokens: Int, system: String) =
        error("GGUF native runtime is unavailable")
    override fun unload() = Unit
}