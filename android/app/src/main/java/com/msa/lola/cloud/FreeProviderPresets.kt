package com.msa.lola.cloud

/** Optional, explicitly configured providers. No tokens or automatic activation. */
data class FreeProviderPreset(val id: String, val label: String, val baseUrl: String, val model: String)
object FreeProviderPresets {
    val all = listOf(
        FreeProviderPreset("ai-msa", "AI_MSA gateway (shared budget)", "https://ai-msa.ifxhelper.trade/v1", "ai-msa-free"),
        FreeProviderPreset("msa-groq-free", "Groq (verify free account)", "https://api.groq.com/openai/v1", "openai/gpt-oss-20b"),
        FreeProviderPreset("msa-openrouter-free", "OpenRouter free", "https://openrouter.ai/api/v1", "openrouter/free"),
    )
    fun find(id: String) = all.firstOrNull { it.id == id }
    fun matches(id: String, baseUrl: String, model: String): Boolean {
        val preset = find(id) ?: return true
        return baseUrl.trimEnd('/') == preset.baseUrl && model == preset.model
    }
}
