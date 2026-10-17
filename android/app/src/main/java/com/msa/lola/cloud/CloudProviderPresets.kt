package com.msa.lola.cloud

/**
 * Cloud-provider presets — one-tap prefills offered by the settings screen.
 *
 * The presets fill the form fields; **Save remains an explicit user action**
 * (and the token is always entered by the user — a preset never implies a
 * credential). This is the same discipline as the original Minda prefill
 * (minda-provider-default-v1): the constants live here, the settings screen
 * only references them — so the "paid default removed from prefill" invariant
 * (the Minda gate asserts api.openai.com / gpt-4o-mini are absent from the
 * SETTINGS screen) holds: those strings live in this file, not the screen.
 *
 * All presets are OpenAI-compatible (/v1/chat/completions), so the
 * [ProviderFactory] / OpenAiCompatibleProvider transport handles them with no
 * per-preset code. The on-device GGUF engine is always the fallback: a
 * preset with no token or a dead network degrades to LOCAL, never to a
 * broken cloud call.
 */
data class CloudProviderPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val model: String,
    val hint: String,
    /**
     * Default cloud priority the preset offers (lower = tried first). The
     * user can change it in the form before Save — this is just the prefill,
     * same discipline as baseUrl/model (a preset never implies a decision).
     */
    val priority: Int,
)

object CloudProviderPresets {
    /** Team self-hosted endpoint (Cyberaman MY) — audited 2026-10-14. */
    val MINDA = CloudProviderPreset(
        id = MindaProviderDefaults.ID,
        label = "Minda (team)",
        baseUrl = MindaProviderDefaults.BASE_URL,
        model = MindaProviderDefaults.MODEL,
        hint = "Team self-hosted Qwen 27B — token from the Cyberaman endpoint.",
        priority = 1,
    )
    /** OpenAI (ChatGPT) — the user asked for the ChatGPT API explicitly. */
    val OPENAI = CloudProviderPreset(
        id = "openai",
        label = "OpenAI (ChatGPT)",
        baseUrl = "https://api.openai.com/v1",
        model = "gpt-4o-mini",
        hint = "OpenAI API key. Cloud only — offline use always falls back to the on-device GGUF engine.",
        priority = 2,
    )
    /** Groq — fast/cheap OpenAI-compatible, useful for the agent tool loop. */
    val GROQ = CloudProviderPreset(
        id = "groq",
        label = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        model = "llama-3.3-70b-versatile",
        hint = "Groq API key (OpenAI-compatible). High-throughput cloud for planning; execution stays on-device.",
        priority = 3,
    )

    /** Order is display order: team endpoint first. */
    val ALL = listOf(MINDA, OPENAI, GROQ)
}
