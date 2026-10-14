package com.msa.lola.cloud

/**
 * Minda — the team's self-hosted OpenAI-compatible endpoint (Cyberaman MY).
 *
 * Single source of truth for the cloud-provider defaults the settings screen
 * offers as a one-tap prefill (button fills the form fields; Save is still an
 * explicit user action). Minda serves a Qwen 27B FP8 model via vLLM behind
 * LiteLLM (audited 2026-10-14: /v1/chat/completions + /v1/models verified,
 * 512K input context). OpenAI-compatible, so no transport changes are needed.
 */
object MindaProviderDefaults {
    const val ID: String = "minda"
    const val BASE_URL: String = "https://minda.cyberaman.my/v1"
    const val MODEL: String = "llm_model_fp8"
}
