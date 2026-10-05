package com.msa.lola.engine
class GgufLocalEngine : LocalEngine {
    override val id = "local-gguf"
    override val isLocal = true
    private var modelPath: String? = null
    override suspend fun loadModel(path: String): ProviderHealth { modelPath = path; return ProviderHealth(false, "GGUF selected; JNI binding not linked yet") }
    override suspend fun unload() { modelPath = null }
    override suspend fun health() = ProviderHealth(false, if (modelPath == null) "No GGUF loaded" else "Native GGUF binding pending")
    override suspend fun generate(request: GenerateRequest): GenerateResult = error("GGUF native inference is not linked; refusing fake local output")
}
