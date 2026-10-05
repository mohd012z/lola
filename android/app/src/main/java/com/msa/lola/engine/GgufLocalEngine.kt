package com.msa.lola.engine

class GgufLocalEngine(
    private val native: GgufNativeBridge = UnavailableGgufNativeBridge()
) : LocalEngine {
    override val id = "local-gguf"
    override val isLocal = true

    private var modelPath: String? = null
    private var ready = false

    override suspend fun loadModel(path: String): ProviderHealth {
        if (!path.endsWith(".gguf", ignoreCase = true)) {
            return ProviderHealth(false, "Model must be a .gguf file")
        }
        native.unload()
        ready = native.loadModel(path)
        modelPath = if (ready) path else null
        return ProviderHealth(
            ready,
            if (ready) "GGUF model loaded" else "Native GGUF runtime unavailable or model load failed"
        )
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
        val text = native.generate(prompt)
        return GenerateResult(text = text, provider = id, local = true)
    }
}
