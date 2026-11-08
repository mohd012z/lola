package com.lola.aigentic

/**
 * Contract for a verified, on-device non-GGUF inference runtime.
 * Implementations must never send prompts to a network service.
 */
interface LocalInference {
    /** True only after a compatible model has been loaded successfully. */
    fun isReady(): Boolean

    /** Blocking local generation; caller is responsible for worker-thread dispatch. */
    @Throws(LocalInferenceUnavailable::class)
    fun generate(prompt: String): String
}

class LocalInferenceUnavailable(message: String) : IllegalStateException(message)

/** Fail-closed default: model management alone is not an inference engine. */
object UnavailableLocalInference : LocalInference {
    override fun isReady(): Boolean = false
    override fun generate(prompt: String): String =
        throw LocalInferenceUnavailable("No verified on-device inference runtime or loaded model")
}
