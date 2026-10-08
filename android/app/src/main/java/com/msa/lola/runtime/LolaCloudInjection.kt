package com.msa.lola.runtime

import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.engine.AIProvider
import com.msa.lola.security.SecretStore

/**
 * P42 — the composition root for REAL cloud injection (thread P19C).
 *
 * This is the ONE place that builds the injected set:
 *
 *   ProviderConfigRepository (public config, DataStore)  +  SecretStore (token, Keystore)
 *     ─► ProviderFactory (single construction point)  ─►  controller.registerProviders(...)
 *
 * The controller owns the router; nothing else builds an OpenAiCompatibleProvider.
 * No configuration  ⟹  empty list  ⟹  fail-closed, exactly today's behavior.
 *
 * [injectNow] is called on startup and (from MainActivity) on every config change,
 * so a provider saved/removed in settings flows into the controller with no restart.
 */
class LolaCloudInjector(
    private val configRepo: ProviderConfigRepository,
    private val secrets: SecretStore,
    private val factory: ProviderFactory,
) {
    suspend fun buildSet(): List<AIProvider> {
        val configs = configRepo.enabledConfigs()
        val tokens = configs.associate { it.id to (secrets.get(it.id) ?: "") }
        return factory.build(configs, tokens)
    }

    suspend fun injectNow(controller: LolaRuntimeController): Int {
        val providers = buildSet()
        controller.registerProviders(providers)
        return providers.size
    }
}
