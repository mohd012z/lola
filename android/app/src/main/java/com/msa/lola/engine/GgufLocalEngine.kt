package com.msa.lola.engine

import com.msa.lola.resource.ResourceDecision
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class GgufLocalEngine(
    private val native: GgufNativeBridge = JniGgufNativeBridge()
) : LocalEngine {
    override val id = "local-gguf"
    override val isLocal = true

    // Serialize native load/generate/unload across local chat and remote jobs.
    private val nativeLock = Mutex()
    private var modelPath: String? = null
    private var ready = false
    private var runtimeConfig = GgufRuntimeConfig()

    override suspend fun loadModel(path: String): ProviderHealth =
        nativeLock.withLock { loadLocked(path, runtimeConfig) }

    suspend fun loadModel(path: String, config: GgufRuntimeConfig): ProviderHealth =
        nativeLock.withLock { loadLocked(path, config) }

    private fun loadLocked(path: String, config: GgufRuntimeConfig): ProviderHealth {
        if (!path.endsWith(".gguf", ignoreCase = true)) {
            return ProviderHealth(false, "Model must be a .gguf file")
        }
        unloadLocked()
        ready = native.loadModel(path, config)
        modelPath = if (ready) path else null
        if (ready) runtimeConfig = config
        return ProviderHealth(
            ready,
            if (ready) "GGUF model loaded" else "Native GGUF runtime unavailable or model load failed"
        )
    }

    suspend fun applyResourceDecision(decision: ResourceDecision): ProviderHealth = nativeLock.withLock {
        val compact = CompactRuntimeOptimizer().plan(decision)
        if (!decision.allowLocalInference || !compact.keepModelResident) {
            unloadLocked()
            return@withLock ProviderHealth(false, "Local inference paused/unloaded by compact resource policy: " + decision.reasons.joinToString(","))
        }
        val next = compact.config
        val path = modelPath
        if (path != null && (next.threads != runtimeConfig.threads || next.contextTokens != runtimeConfig.contextTokens)) {
            return@withLock loadLocked(path, next)
        }
        runtimeConfig = next
        healthLocked()
    }

    override suspend fun unload() = nativeLock.withLock { unloadLocked() }

    private fun unloadLocked() {
        native.unload()
        modelPath = null
        ready = false
    }

    override suspend fun health(): ProviderHealth = nativeLock.withLock { healthLocked() }

    private fun healthLocked(): ProviderHealth = when {
        !ready || modelPath == null -> ProviderHealth(false, "No ready GGUF model")
        else -> ProviderHealth(true, "GGUF model ready")
    }

    override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult = nativeLock.withLock {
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
        GenerateResult(text = text, provider = id, local = true)
    }
}