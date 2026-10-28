package com.lola.aigentic

import java.net.URI

/**
 * FreeLLMAPI adapter for the existing ChatClient pipeline.
 *
 * The gateway must be explicitly enabled through ProviderRoutingPolicy.
 * A gateway is treated as one provider; upstream failover belongs to the gateway.
 * No new provider credentials, network permissions or paid endpoints are enabled here.
 */
class FreeLlmApiClient : ChatClient() {
    companion object {
        const val FAST_MODEL = "auto:fast"
        const val BALANCED_MODEL = "auto:balanced"

        fun validate(p: Provider) {
            require(p.enabled) { "gateway provider is disabled" }
            require(p.format == "openai") { "gateway requires OpenAI-compatible format" }
            val uri = URI(p.baseUrl)
            require(uri.scheme.equals("https", ignoreCase = true)) { "gateway requires HTTPS" }
            require(!uri.host.isNullOrBlank()) { "gateway host is missing" }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null) {
                "gateway URL must not contain credentials, query or fragment"
            }
            require(uri.path.isNullOrEmpty() || uri.path == "/") {
                "gateway base URL must be origin-only: ChatClient appends /v1/chat/completions"
            }
            require(p.model.isNotBlank()) { "gateway model is missing" }
        }
    }

    override fun complete(p: Provider, messages: List<ChatMessage>): String {
        validate(p)
        return super.complete(p, messages)
    }
}
