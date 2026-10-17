package com.msa.lola.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
 * enabled, priority. The API token lives exclusively in [com.msa.lola.security.SecretStore]
 * and is NEVER a key in this file. (Enforced by P40-style source gate + the
 * token-absence JVM/instrumentation tests.)
 */
data class ProviderConfig(
    val id: String,
    val baseUrl: String,
    val model: String,
    val enabled: Boolean,
    /**
     * Explicit cloud priority (lower = tried first). ChatGPT-API slice:
     * before this, the injection order was the DataStore key order —
     * ALPHABETICAL (groq, minda, openai) — so "team first" was a lie and the
     * CLOUD mode's "first" was a coin flip. Defaults to 100: a provider with
     * no explicit priority sorts after prioritized ones, tie-broken by id
     * (deterministic, never map-order).
     */
    val priority: Int = 100,
) {
    init {
        require(id.isNotBlank())
        require(baseUrl.isNotBlank())
        require(model.isNotBlank())
    }
}

class ProviderConfigRepository(private val context: Context) {
    private fun key(name: String) = stringPreferencesKey("provider.$name")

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
            p[intPreferencesKey("provider.${config.id}.priority")] = config.priority
        }
    }

    suspend fun get(providerId: String): ProviderConfig? {
        val p = context.providerDataStore.data.first()
        val id = p[key("$providerId.id")] ?: return null
        val base = p[key("$providerId.baseUrl")] ?: return null
        val model = p[key("$providerId.model")] ?: return null
        return ProviderConfig(
            id, base, model,
            p[booleanPreferencesKey("provider.$providerId.enabled")] ?: true,
            p[intPreferencesKey("provider.$providerId.priority")] ?: 100,
        )
    }

    suspend fun remove(providerId: String) {
        context.providerDataStore.edit { p ->
            p.remove(key("$providerId.id"))
            p.remove(key("$providerId.baseUrl"))
            p.remove(key("$providerId.model"))
            p.remove(booleanPreferencesKey("provider.$providerId.enabled"))
            p.remove(intPreferencesKey("provider.$providerId.priority"))
        }
    }

    /**
     * The P19C hand-off shape: public config for every enabled provider,
     * in EXPLICIT PRIORITY ORDER (lower [ProviderConfig.priority] first,
     * tie-broken by id — deterministic, never store/iteration order).
     * The caller pairs each with a [com.msa.lola.security.SecretStore] token
     * to build [com.msa.lola.engine.ExternalProviderConfig]. Before the
     * ChatGPT-API slice this returned DataStore iteration order, so the
     * router's "first healthy provider" was a coin flip across providers.
     */
    suspend fun enabledConfigs(): List<ProviderConfig> =
        ids.first().mapNotNull { get(it)?.takeIf { c -> c.enabled } }
            .sortedWith(compareBy({ it.priority }, { it.id }))
}