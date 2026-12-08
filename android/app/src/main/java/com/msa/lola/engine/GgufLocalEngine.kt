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
        // Retry with smaller context only for context allocation failures.
        val effective = if (!ready && config.contextTokens > 512 && native.lastError().startsWith("Context allocation failed")) {
            val compact = config.copy(contextTokens = 512, maxNewTokens = minOf(config.maxNewTokens, 128))
            ready = native.loadModel(path, compact)
            compact
        } else config
        modelPath = if (ready) path else null
        if (ready) runtimeConfig = effective
        return ProviderHealth(
            ready,
            if (ready) "GGUF model loaded" else native.lastError()
        )
    }

    suspend fun applyResourceDecision(decision: ResourceDecision): ProviderHealth {
        val compact = CompactRuntimeOptimizer().plan(decision)
        if (!decision.allowLocalInference || !compact.keepModelResident) {
            unload()
            return ProviderHealth(false, "Local inference paused/unloaded by compact resource policy: " + decision.reasons.joinToString(","))
        }
        val next = compact.config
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

    override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
        check(ready && modelPath != null) { "GGUF model is not ready" }
        // P45: a Stop pressed before the local engine starts is a clean cancel (no work).
        if (cancellation.cancelled) throw com.msa.lola.engine.Cancelled("generation cancelled")
        val prompt = request.system?.takeIf { it.isNotBlank() }
            ?.let { "$it\n\n${request.prompt}" }
            ?: request.prompt
        // A blocking native call cannot be interrupted mid-token (P19I territory); the
        // guarantee is that a cancelled generation is reported CANCELLED, not DONE.
        val text = native.generate(prompt, runtimeConfig.maxNewTokens)
        if (cancellation.cancelled) throw com.msa.lola.engine.Cancelled("generation cancelled after local inference")
        return GenerateResult(text = text, provider = id, local = true)
    }
}