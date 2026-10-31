package com.lola.aigentic

/**
 * Fail-closed cloud-history filter.
 *
 * Locally generated file observations use role assistant_local and are never
 * included in a provider wire request. Older sessions may have saved those
 * observations under the assistant role, so known legacy no-consent/local
 * markers are also excluded. User messages and ordinary remote assistant
 * messages retain the current history behavior.
 *
 * Independent from Android APIs so this policy can be tested with kotlinc.
 */
internal object ChatHistoryPrivacy {
    fun maySend(role: String, content: String): Boolean {
        if (role == "user") return true
        if (role != "assistant") return false
        val body = content.trimStart()
        return !body.startsWith("(L0:local)") &&
            !body.startsWith("[L0 · no provider enabled]") &&
            !body.contains("[Local-only observations")
    }
}
