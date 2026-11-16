package com.msa.lola.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.providerDataStore by preferencesDataStore(name = "provider_config")

/**
 * P19B — non-secret provider configuration (the "Public config" half of the
 * two-store split). Backed by DataStore (transactional, survives relaunch).
 *
 * INVARIANT: this store holds ONLY public settings — id, base URL, model,
 * enabled. The API token lives exclusively in [com.msa.lola.security.SecretStore]
 * and is NEVER a key in this file. (Enforced by P40-style source gate + the
 * token-absence JVM/instrumentation tests.)
 */
data class ProviderConfig(
    val id: String,
    val baseUrl: String,
    val model: String,
    val enabled: Boolean,
) {
    init {
        require(id.isNotBlank())
        require(baseUrl.isNotBlank())
        require(model.isNotBlank())
    }
}

class ProviderConfigRepository(private val context: Context) {
    private fun key(name: String) = stringPreferencesKey("provider.$name")

    /** Emits for every DataStore configuration change, including edits to existing providers. */
    val changes: Flow<Unit> = context.providerDataStore.data.map { Unit }

    /** All configured provider ids. */
    val ids: Flow<List<String>> = context.providerDataStore.data.map { p ->
        val result = mutableListOf<String>()
        for ((k, v) in p.asMap()) {
            val name = k.name
            if (name.startsWith("provider.") && name.endsWith(".id")) {
                result.add(name.removePrefix("provider.").removeSuffix(".id"))
            }
        }
        result
    }

    suspend fun save(config: ProviderConfig) {
        context.providerDataStore.edit { p ->
            p[key("${config.id}.id")] = config.id
            p[key("${config.id}.baseUrl")] = config.baseUrl
            p[key("${config.id}.model")] = config.model
            p[booleanPreferencesKey("provider.${config.id}.enabled")] = config.enabled
        }
    }

    suspend fun get(providerId: String): ProviderConfig? {
        val p = context.providerDataStore.data.first()
        val id = p[key("$providerId.id")] ?: return null
        val base = p[key("$providerId.baseUrl")] ?: return null
        val model = p[key("$providerId.model")] ?: return null
        return ProviderConfig(id, base, model, p[booleanPreferencesKey("provider.$providerId.enabled")] ?: true)
    }

    suspend fun remove(providerId: String) {
        context.providerDataStore.edit { p ->
            p.remove(key("$providerId.id"))
            p.remove(key("$providerId.baseUrl"))
            p.remove(key("$providerId.model"))
            p.remove(booleanPreferencesKey("provider.$providerId.enabled"))
        }
    }

    /**
     * The P19C hand-off shape: public config for every enabled provider.
     * The caller pairs each with a [com.msa.lola.security.SecretStore] token
     * to build [com.msa.lola.engine.ExternalProviderConfig].
     */
    suspend fun enabledConfigs(): List<ProviderConfig> =
        ids.first().mapNotNull { get(it)?.takeIf { c -> c.enabled } }
}