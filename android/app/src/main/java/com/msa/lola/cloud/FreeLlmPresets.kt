package com.msa.lola.cloud

/**
 * P49 — free-tier cloud provider presets (freellmapi study 2026-10-28).
 *
 * One-tap prefills for the provider settings screen (the Minda pattern from
 * [MindaProviderDefaults]): each entry is a NO-CREDIT-CARD free tier from the
 * open-free-llm-api/awesome-freellm-apis catalog (verified 2026-10-28). The
 * user still explicitly saves config + token — a preset changes what the form
 * SHOWS, not what the app ships (same invariant as the Minda defaults).
 *
 * The rate-limit fields are the DOCUMENTED free-tier limits for the pinned
 * model (Groq 14k TPM/18 RPM per key, Mistral La Plateforme, Cerebras,
 * OpenRouter `:free`, NVIDIA NIM 40 RPM) — they feed the in-app [QuotaGuard]
 * pacing, not billing. `rpm`/`tpm` are conservative (below the documented
 * ceiling) so the guard paces before the server 429s.
 */
data class FreeLlmPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val model: String,
    val rpm: Int,
    val tpm: Int,
    val keyUrl: String,
    val note: String,
)

object FreeLlmPresets {
    /** The team's self-hosted endpoint — primary, no free-tier ceiling. */
    val MINDA = FreeLlmPreset(
        id = MindaProviderDefaults.ID,
        label = "Minda (team)",
        baseUrl = MindaProviderDefaults.BASE_URL,
        model = MindaProviderDefaults.MODEL,
        rpm = 60,
        tpm = 1_000_000,
        keyUrl = "",
        note = "Team endpoint (512K ctx) — the team key is preloaded on the host.",
    )

    val GROQ = FreeLlmPreset(
        id = "groq",
        label = "Groq (free)",
        baseUrl = "https://api.groq.com/openai/v1",
        model = "groq/compound",
        rpm = 14,
        tpm = 12_000,
        keyUrl = "https://console.groq.com/keys",
        note = "No card. ~14k TPM per key — fast, small daily budget.",
    )

    val CEREBRAS = FreeLlmPreset(
        id = "cerebras",
        label = "Cerebras (free)",
        baseUrl = "https://api.cerebras.ai/v1",
        model = "llama3.1-70b",
        rpm = 25,
        tpm = 100_000,
        keyUrl = "https://cloud.cerebras.ai/",
        note = "No card. Very high TPS; 70B Llama on the free tier.",
    )

    val MISTRAL = FreeLlmPreset(
        id = "mistral",
        label = "Mistral (free)",
        baseUrl = "https://api.mistral.ai/v1",
        model = "mistral-small-latest",
        rpm = 10,
        tpm = 150_000,
        keyUrl = "https://console.mistral.ai/api-keys",
        note = "No card. La Plateforme free tier (256K ctx models).",
    )

    val OPENROUTER = FreeLlmPreset(
        id = "openrouter",
        label = "OpenRouter (free)",
        baseUrl = "https://openrouter.ai/api/v1",
        model = "nvidia/nemotron-3-ultra-550b-a55b:free",
        rpm = 20,
        tpm = 100_000,
        keyUrl = "https://openrouter.ai/settings/keys",
        note = "No card. `:free` models; 1M ctx on Nemotron 3 Ultra.",
    )

    val NVIDIA_NIM = FreeLlmPreset(
        id = "nvidia_nim",
        label = "NVIDIA NIM (free)",
        baseUrl = "https://integrate.api.nvidia.com/v1",
        model = "z-ai/glm-5.2",
        rpm = 30,
        tpm = 200_000,
        keyUrl = "https://build.nvidia.com/settings/api-keys",
        note = "Phone verification at signup. 134 free models, 1M ctx.",
    )

    /** All presets, in the order the settings screen should offer them. */
    val ALL: List<FreeLlmPreset> = listOf(MINDA, GROQ, CEREBRAS, MISTRAL, OPENROUTER, NVIDIA_NIM)

    /** The pacing table: preset id -> (rpm, tpm). The router consults this. */
    fun quotaFor(id: String): Pair<Int, Int>? =
        ALL.firstOrNull { it.id == id }?.let { it.rpm to it.tpm }
}
