package com.msa.lola.cloud

import com.msa.lola.data.ProviderConfig
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.GenerateRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P42 — a cheap "test connection" probe for the settings screen (architecture §5:
 * "test connection triggers a REACHABLE + AUTHENTICATED probe and shows the
 * resulting state").
 *
 * The probe builds the provider through the SAME factory the runtime uses (so it
 * tests exactly what gets injected) and runs one tiny generate() against it.
 * [test] is suspend AND moves its own network round-trip to
 * Dispatchers.Default (recheck #5 — the settings button launches on the main
 * thread), so it is safe to call from any dispatcher. The returned text names
 * the failure kind; it never contains the token.
 */
class ProviderProbe(private val factory: ProviderFactory) {

    /**
     * Recheck #5 (Anam screenshot: "ServerFailure: provider error
     * (NetworkOnMainThreadException)"): the settings "Test connection" button
     * launches on the MAIN thread; the network round-trip must therefore be
     * moved off-main HERE — self-contained, independent of the caller's
     * dispatcher — exactly like the chat path (LolaChatBridge wraps
     * provider.generate in Dispatchers.Default). Before this, every Test
     * connection on a real device threw NetworkOnMainThreadException and was
     * misclassified as a server failure (the transport is fine; the thread was
     * not).
     */
    suspend fun test(config: ProviderConfig, token: String, prompt: String = "ping"): String {
        val provider: AIProvider = factory.create(config, token)
            ?: return "Not injectable (must be enabled, non-blank token, https base URL)."
        return withContext(Dispatchers.Default) {
            try {
                provider.generate(GenerateRequest(prompt = prompt))
                "Reachable + authenticated (provider ${provider.id} answered)."
            } catch (e: Exception) {
                "Reachability probe: " + e.message
            }
        }
    }
}