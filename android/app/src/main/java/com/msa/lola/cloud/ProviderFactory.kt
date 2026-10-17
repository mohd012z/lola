package com.msa.lola.cloud

import com.msa.lola.data.ProviderConfig
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.ExternalProviderConfig
import com.msa.lola.engine.OpenAiCompatibleProvider
import com.msa.lola.engine.ProviderTransport
import com.msa.lola.engine.UrlConnectionTransport

/**
 * P42 — the single place that CONSTRUCTS cloud providers (thread P19C).
 *
 * The UI never builds `OpenAiCompatibleProvider(...)`; it (and the brain
 * adapter) go through the factory. A new backend (Groq-compatible, a LOLA
 * server, ...) satisfies `AIProvider` and is added here without touching the
 * router or the controller.
 *
 * Fail-closed + explicit: a provider is emitted only when it is ENABLED, has a
 * non-blank token, and a valid HTTPS base URL. Disabled/credential-less
 * providers are SKIPPED (never a placeholder that pretends to be ready), so a
 * misconfigured app degrades to local rather than to a dead cloud call.
 *
 * The token is passed by value for this request's lifetime only — it is not
 * stored by the factory (see architecture §3.2).
 */
// open: ProviderProbeTest subclasses this to inject a fake provider and
// verify the probe's thread behaviour without a real network.
open class ProviderFactory(
    private val transport: ProviderTransport = UrlConnectionTransport(),
) {
    // open (with the class): see above.
    open fun create(config: ProviderConfig, token: String): AIProvider? {
        if (!config.enabled) return null
        if (token.isBlank()) return null
        // HTTPS is required for credential-bearing traffic (ExternalProviderConfig enforces it too).
        if (!config.baseUrl.startsWith("https://")) return null
        val external = ExternalProviderConfig(
            id = config.id,
            baseUrl = config.baseUrl,
            model = config.model,
            apiKey = token,
        )
        return OpenAiCompatibleProvider(external, transport)
    }

    /**
     * Build every injectable provider from the configured set. `tokens` maps
     * provider id -> token (from the [com.msa.lola.security.SecretStore]); an
     * id with no token is skipped.
     */
    fun build(configs: List<ProviderConfig>, tokens: Map<String, String>): List<AIProvider> =
        configs.mapNotNull { c ->
            val token = tokens[c.id]
            if (token != null) create(c, token) else null
        }
}