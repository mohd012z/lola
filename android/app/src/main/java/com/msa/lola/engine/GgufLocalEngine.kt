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

    /** Offline deep-dive: whether the JNI runtime in THIS APK is the real
     * llama.cpp build (false = stub, every load fails). Non-JNI bridges
     * (tests) report true — the flag only exists on the JNI bridge. */
    fun nativeBridgePackaged(): Boolean =
        (native as? JniGgufNativeBridge)?.runtimePackaged() ?: true

    override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
        check(ready && modelPath != null) { "GGUF model is not ready" }
        // P45: a Stop pressed before the local engine starts is a clean cancel (no work).
        if (cancellation.cancelled) throw com.msa.lola.engine.Cancelled("generation cancelled")
        // Offline deep-dive: pass system + prompt SEPARATELY so the JNI can
        // apply the model's chat template (instruct models need it). When the
        // caller gave no system, use the offline default — including
        // /no_think so Qwen3 (a thinking model) spends the token budget on the
        // answer, not the reasoning block.
        val system = request.system?.takeIf { it.isNotBlank() } ?: OFFLINE_DEFAULT_SYSTEM
        val text = native.generate(request.prompt, runtimeConfig.maxNewTokens, system)
        if (cancellation.cancelled) throw com.msa.lola.engine.Cancelled("generation cancelled after local inference")
        return GenerateResult(text = text, provider = id, local = true)
    }
}

/**
 * The offline default system instruction. Kept short (it costs context tokens)
 * and generic (the selected agent's persona, when set, OVERRIDES it via
 * request.system — the chat path already prepends the persona there).
 * The JNI applies the model's chat template to (system, prompt); for thinking
 * models like Qwen3 the short budget is handled by the larger maxNewTokens,
 * not a /no_think token (that toggle is template-kwargs, unavailable here).
 */
internal const val OFFLINE_DEFAULT_SYSTEM =
    "You are a helpful, concise assistant. Answer directly and completely."