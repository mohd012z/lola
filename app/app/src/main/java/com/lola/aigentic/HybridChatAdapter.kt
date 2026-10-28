package com.lola.aigentic

/**
 * Opt-in hybrid dispatcher. It never treats a missing GGUF engine as available.
 * Provider resolution MUST happen in ChatRunner before dispatch.
 */
class HybridChatAdapter(
    private val defaultClient: ChatClient,
    private val gatewayClient: ChatClient = FreeLlmApiClient(),
    private val localComplete: ((List<ChatMessage>) -> String)? = null,
    var mode: HybridInferencePolicy.Mode = HybridInferencePolicy.Mode.HYBRID,
    var localOnly: Boolean = false,
    var cloudConsent: Boolean = true,
    var preferLocal: Boolean = true
) {
    fun complete(provider: Provider?, messages: List<ChatMessage>): String {
        val decision = HybridInferencePolicy.choose(
            mode, localOnly, localComplete != null, provider, cloudConsent, preferLocal
        )
        return when (decision.route) {
            HybridInferencePolicy.Route.LOCAL ->
                requireNotNull(localComplete) { "local inference runtime unavailable" }(messages)
            HybridInferencePolicy.Route.UNAVAILABLE ->
                throw IllegalStateException(decision.reason)
            HybridInferencePolicy.Route.CLOUD -> {
                val p = requireNotNull(provider)
                if (p.id.startsWith("freellmapi-", ignoreCase = true)) {
                    gatewayClient.complete(p, messages)
                } else {
                    defaultClient.complete(p, messages)
                }
            }
        }
    }
}
