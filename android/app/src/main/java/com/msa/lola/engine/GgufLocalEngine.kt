package com.msa.lola.engine

import com.msa.lola.resource.ResourceDecision

class GgufLocalEngine(
    private val native: GgufNativeBridge = JniGgufNativeBridge()
) : LocalEngine {
    override val id = "local-gguf"
    override val isLocal = true

    private var modelPath: String? = null
    private var ready = false
    private var runtimeConfig = GgufRuntimeConfig()

    override suspend fun loadModel(path: String): ProviderHealth =
        loadModel(path, runtimeConfig)

    suspend fun loadModel(path: String, config: GgufRuntimeConfig): ProviderHealth {
        if (!path.endsWith(".gguf", ignoreCase = true)) {
            return ProviderHealth(false, "Model must be a .gguf file")
        }
        native.unload()
        ready = native.loadModel(path, config)
        modelPath = if (ready) path else null
        if (ready) runtimeConfig = config
        return ProviderHealth(
            ready,
            if (ready) "GGUF model loaded" else "Native GGUF runtime unavailable or model load failed"
        )
    }

    suspend fun applyResourceDecision(decision: ResourceDecision): ProviderHealth {
        if (!decision.allowLocalInference) {
            unload()
            return ProviderHealth(false, "Local inference paused by resource governor: " + decision.reasons.joinToString(","))
        }
        val next = GgufRuntimeConfig(
            threads = decision.maxThreads,
            contextTokens = decision.maxContextTokens,
            maxNewTokens = decision.maxNewTokens,
        )
        val path = modelPath
        if (path != null && (next.threads != runtimeConfig.threads || next.contextTokens != runtimeConfig.contextTokens)) {
            return loadModel(path, next)
        }
        runtimeConfig = next
        return health()
    }

    override suspend fun unload() {
        native.unload()
        modelPath = null
        ready = false
    }

    override suspend fun health(): ProviderHealth = when {
        !ready || modelPath == null -> ProviderHealth(false, "No ready GGUF model")
        else -> ProviderHealth(true, "GGUF model ready")
    }

    override suspend fun generate(request: GenerateRequest): GenerateResult {
        check(ready && modelPath != null) { "GGUF model is not ready" }
        val prompt = request.system?.takeIf { it.isNotBlank() }
            ?.let { "$it\n\n${request.prompt}" }
            ?: request.prompt
        val text = native.generate(prompt, runtimeConfig.maxNewTokens)
        return GenerateResult(text = text, provider = id, local = true)
    }
}
