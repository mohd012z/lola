package com.lola.aigentic

/**
 * Resolves a provider edit without exposing the stored credential to WebView.
 *
 * The UI sends a blank API key when editing: this is intentionally interpreted
 * as "keep the current key", not "erase the credential". New providers may use
 * an empty key (for locally hosted OpenAI-compatible servers).
 */
internal object ProviderEditPolicy {
    fun merge(existing: Provider?, draft: Provider): Provider = draft.copy(
        id = existing?.id ?: draft.id,
        apiKey = if (draft.apiKey.isBlank()) existing?.apiKey.orEmpty() else draft.apiKey,
        format = draft.format.trim().ifEmpty {
            existing?.format?.takeIf { it.isNotBlank() } ?: "openai"
        },
    )
}
