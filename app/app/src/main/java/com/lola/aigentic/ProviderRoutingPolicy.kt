package com.lola.aigentic

/**
 * Route only through an explicitly enabled model provider.
 *
 * An explicit session binding is a restriction, not a license to send to a
 * different model. If a bound provider was disabled or removed, return null
 * (L0 fallback) rather than leaking prompts to a different active provider.
 * An unbound session follows the first enabled provider.
 *
 * This guards ALL three request entry points: main chat, floating mini-chat
 * and the independent AI assistant panel.
 */
internal object ProviderRoutingPolicy {
    fun resolve(providers: List<Provider>, boundId: String?): Provider? {
        val selected = boundId?.trim()?.takeIf { it.isNotEmpty() }
        return if (selected != null) {
            providers.firstOrNull { it.enabled && it.id == selected }
        } else {
            providers.firstOrNull { it.enabled }
        }
    }
}
