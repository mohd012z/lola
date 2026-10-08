package com.msa.lola.cloud

import com.msa.lola.data.ProviderConfig
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.GenerateRequest

/**
 * P42 — a cheap "test connection" probe for the settings screen (architecture §5:
 * "test connection triggers a REACHABLE + AUTHENTICATED probe and shows the
 * resulting state").
 *
 * The probe builds the provider through the SAME factory the runtime uses (so it
 * tests exactly what gets injected) and runs one tiny generate() against it.
 * [test] is suspend — callers run it on a coroutine dispatcher so the (blocking)
 * network round-trip never stalls the main thread. The returned text names the
 * failure kind; it never contains the token.
 */
class ProviderProbe(private val factory: ProviderFactory) {

    suspend fun test(config: ProviderConfig, token: String, prompt: String = "ping"): String {
        val provider: AIProvider = factory.create(config, token)
            ?: return "Not injectable (must be enabled, non-blank token, https base URL)."
        return try {
            provider.generate(GenerateRequest(prompt = prompt))
            "Reachable + authenticated (provider ${provider.id} answered)."
        } catch (e: Exception) {
            "Reachability probe: " + e.message
        }
    }
}
